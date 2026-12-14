/* APRS message composer.  It owns no frame/modem code: MENU asks the root to
 * load TX for construction and MODEM for the one-shot transmission. */
#include "aprs_app.h"
#include "aprs_assets.h"

#define SETTLE_TICKS   80u
#define BUSY_MAX       60u
#define DEST_MAX       9u
#define TEXT_MAX_LEN   67u
#define ROW_CHARS      18u

enum { FIELD_DEST = 0u, FIELD_TEXT };
enum { MSG_IDLE = 0u, MSG_SENT, MSG_ACK, MSG_FAILED, MSG_BAD_DEST, MSG_EMPTY };

typedef struct __attribute__((may_alias)) {
    const app_api_t *A;
    uint8_t previous, field, mode, busy_for;
    uint8_t pending_key, pending_pos, cycle, status;
    uint16_t pending_ticks;
    bool pending, running, redraw, request_send;
    int32_t rx;
} msg_state_t;

_Static_assert(sizeof(msg_state_t) <= APRS_LEAF_STATE_MAX,
               "APRS message state exceeds the shared leaf slot");
#define m APRS_LEAF_STATE(msg_state_t)

static uint8_t *length(void)
{
    return m.field == FIELD_DEST ? &aprs.w->message.destination_len
                                 : &aprs.w->message.text_len;
}

static char *content(void)
{
    return m.field == FIELD_DEST ? aprs.w->message.destination : aprs.w->message.text;
}

static uint8_t limit(void)
{
    return m.field == FIELD_DEST ? DEST_MAX : TEXT_MAX_LEN;
}

static void settle(void)
{
    m.pending = false;
    m.pending_key = APP_KEY_INVALID;
    m.cycle = 0u;
    m.pending_ticks = 0u;
}

static bool insert(char value)
{
    char *s = content();
    uint8_t *n = length();
    if (*n >= limit()) return false;
    s[(*n)++] = value;
    return true;
}

static void erase(void)
{
    settle();
    char *s = content();
    uint8_t *n = length();
    (void)s;
    if (*n) (*n)--;
}

static void number(uint8_t key)
{
    char *s = content();
    if (m.mode == 2u) {
        settle();
        insert((char)('0' + key));
        return;
    }
    char group[EDIT_KEYMAP_STRIDE];
    m.A->asset_read((uint16_t)(EDIT_KEYMAP + key * EDIT_KEYMAP_STRIDE),
                    group, sizeof group);
    if (m.pending && m.pending_key == key) {
        if (!group[++m.cycle]) m.cycle = 0u;
    } else {
        settle();
        if (!insert(' ')) return;
        m.pending = true;
        m.pending_key = key;
        m.pending_pos = (uint8_t)(*length() - 1u);
    }
    char value = group[m.cycle];
    if (m.field == FIELD_TEXT && m.mode == 1u && value >= 'A' && value <= 'Z')
        value += 'a' - 'A';
    s[m.pending_pos] = value;
    m.pending_ticks = 0u;
}

static bool destination_ok(void)
{
    const char *s = aprs.w->message.destination;
    const uint8_t n = aprs.w->message.destination_len;
    if (!n || n > DEST_MAX || s[0] == '-' || s[n - 1u] == '-') return false;
    uint8_t hyphens = 0u;
    for (uint8_t i = 0u; i < n; i++) {
        const char c = s[i];
        if (c == '-') { if (++hyphens > 1u) return false; }
        else if (!((c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9'))) return false;
    }
    return true;
}

static bool newest_is_ack(void)
{
    app_aprs_frame_t *frame = &aprs.w->page.rx.frame;
    if (m.A->aprs_ctl(APP_APRS_READ, 0u, frame) < 0 || frame->len < 20u)
        return false;
    const uint8_t *f = frame->buf;
    const unsigned end = frame->len - 2u;
    unsigned e = 13u;
    while (e < end && !(f[e] & 1u)) e += 7u;
    const unsigned i = e + 3u;
    const uint8_t id = aprs.w->message.last_id;
    if (!id || i + 16u > end || f[i] != ':' || f[i + 10u] != ':' ||
        f[i + 11u] != 'a' || f[i + 12u] != 'c' || f[i + 13u] != 'k')
        return false;

    for (uint8_t x = 0u; x < sizeof aprs.w->message.own; x++)
        if (f[i + 1u + x] != (uint8_t)aprs.w->message.own[x]) return false;

    uint8_t units = id, tens = 0u;
    while (units >= 10u) { units = (uint8_t)(units - 10u); tens++; }
    return f[i + 14u] == (uint8_t)('0' + tens) &&
           f[i + 15u] == (uint8_t)('0' + units);
}

static void draw(void)
{
    const app_api_t *A = m.A;
    char ui[MSG_UI_LEN] __attribute__((aligned(4)));
    char row[ROW_CHARS + 1u];
    A->battery_sample();
    A->asset_read(MSG_UI, ui, sizeof ui);
    A->display_clear(); A->status_clear();
    A->print_inverse(ui + MSG_T_TITLE, 2u, 0u, true, true, 34u);
    A->draw_battery();

    row[0] = 'T'; row[1] = 'O'; row[2] = ':';
    uint8_t n = aprs.w->message.destination_len;
    for (uint8_t i = 0u; i < n; i++) row[3u + i] = aprs.w->message.destination[i];
    row[3u + n] = '\0';
    (m.field == FIELD_DEST ? A->print_bold : A->print_normal)(row, 0u, 0u, 0u);

    const char *text = aprs.w->message.text;
    n = aprs.w->message.text_len;
    for (uint8_t line = 0u; line < 4u; line++) {
        const uint8_t start = (uint8_t)(line * ROW_CHARS);
        uint8_t count = 0u;
        while (count < ROW_CHARS && start + count < n) {
            row[count] = text[start + count]; count++;
        }
        row[count] = '\0';
        (m.field == FIELD_TEXT ? A->print_bold : A->print_normal)
            (row, 0u, 0u, (uint8_t)(line + 1u));
    }

    /* A small insertion mark; the destination starts after "TO:". */
    if (m.field == FIELD_DEST) {
        const int16_t x = (int16_t)((3u + aprs.w->message.destination_len) * 7u);
        A->draw_line(A->fb, x, 7, (int16_t)(x + 5), 7, true);
    } else {
        uint8_t line = 0u, col = aprs.w->message.text_len;
        while (col >= ROW_CHARS) { col = (uint8_t)(col - ROW_CHARS); line++; }
        const int16_t y = (int16_t)((line + 2u) * 8u - 1u);
        A->draw_line(A->fb, (int16_t)(col * 7u), y,
                     (int16_t)(col * 7u + 5u), y, true);
    }

    const char *bottom = m.status == MSG_SENT ? ui + MSG_T_WAIT :
                         m.status == MSG_ACK ? ui + MSG_T_ACK :
                         m.status == MSG_FAILED ? ui + MSG_T_FAILED :
                         m.status == MSG_BAD_DEST ? ui + MSG_T_BAD_DEST :
                         m.status == MSG_EMPTY ? ui + MSG_T_EMPTY :
                         m.field == FIELD_DEST ? ui + MSG_T_DEST_HINT :
                                                 ui + MSG_T_TEXT_HINT;
    uint8_t bottom_len = 0u;
    while (bottom[bottom_len]) bottom_len++;
    A->print_inverse(bottom, 2u, 6u, false, true,
                     (uint8_t)(2u + bottom_len * 4u));
    A->asset_read((uint16_t)(EDIT_UI + EDIT_T_MODE_UP + m.mode * 4u),
                  row, 4u);
    A->print_inverse(row, 115u, 6u, false, true, 127u);
    A->blit_status(); A->blit_full();
}

static void press(uint8_t key)
{
    if (key == APP_KEY_PTT) return;
    m.status = MSG_IDLE;
    if (key == APP_KEY_EXIT) m.running = false;
    else if (key == APP_KEY_K10_VM) {
        settle(); m.field ^= 1u; m.mode = 0u;
    } else if (key == APP_KEY_UP) {
        settle(); m.field = FIELD_DEST; m.mode = 0u;
    } else if (key == APP_KEY_DOWN) {
        settle(); m.field = FIELD_TEXT; m.mode = 0u;
    } else if (key == APP_KEY_MENU) {
        settle();
        if (!destination_ok()) m.status = MSG_BAD_DEST;
        else if (!aprs.w->message.text_len) m.status = MSG_EMPTY;
        else { m.status = MSG_IDLE; m.request_send = true; }
    } else if (key == APP_KEY_F) erase();
    else if (key == APP_KEY_STAR) {
        settle();
        if (m.field == FIELD_DEST) m.mode = m.mode == 2u ? 0u : 2u;
        else if (++m.mode >= 3u) m.mode = 0u;
    } else if (key <= APP_KEY_9) number(key);
    m.redraw = true;
}

static void msg_enter(uint8_t held_key, bool resume)
{
    memset(&m, 0, sizeof m);
    m.A = aprs.A;
    m.previous = held_key;
    m.running = true;
    m.request_send = false;
    m.redraw = true;
    if (resume) {
        m.status = aprs.tx_result == 1u ? MSG_SENT : MSG_FAILED;
        if (aprs.tx_result == 1u) {
            aprs.w->message.last_id = aprs.w->message.id;
            if (++aprs.w->message.id > 99u) aprs.w->message.id = 1u;
        }
        aprs.tx_result = 0u;
        m.field = FIELD_TEXT;
    }
    /* APRS RX explicitly selects the FM discriminator output before sampling
     * PA4. TX leaves its tone path selected, so Messages must do the same on
     * every entry, especially when returning from the modem. */
    m.A->set_af(APP_AF_FM);
    m.A->delay_ms(50u);
    /* The first poll starts RX clean, after both the target leaf and the AF path
     * are live: the previous screen stopped it when it left. */
    m.rx = m.A->aprs_ctl(APP_APRS_POLL, 0u, NULL);
    m.A->backlight_on();
    aprs.nav_locked = false;
}

static uint8_t msg_step(uint8_t key)
{
    const int32_t rx = m.A->aprs_ctl(APP_APRS_POLL, 0u, NULL);
    if (rx != m.rx) {
        m.rx = rx;
        if (newest_is_ack()) {
            m.status = MSG_ACK; m.redraw = true; m.A->backlight_on();
        }
    }
    /* Match APRS RX: do not spend a frame's 53 ms sample-ring margin on key,
     * display or ADC work while a slicer is receiving a plausible frame. */
    if (m.A->aprs_ctl(APP_APRS_BUSY, 0u, NULL) && ++m.busy_for < BUSY_MAX) {
        m.A->backlight_update();
        return APRS_ACT_NONE;
    }
    m.busy_for = 0u;
    if (m.redraw) { m.redraw = false; draw(); }
    if (key != APP_KEY_INVALID && key != m.previous) press(key);
    m.previous = key;
    if (m.pending && ++m.pending_ticks >= SETTLE_TICKS) { settle(); m.redraw = true; }
    m.A->backlight_update();
    if (!m.running) return APRS_ACT_EXIT;
    if (m.request_send) { m.request_send = false; return APRS_ACT_SEND_MSG; }
    return APRS_ACT_NONE;
}

static void msg_leave(void)
{
    settle();
    /* Nothing polls on TX and Edit, nor during a transmission: no sampling. */
    m.A->aprs_ctl(APP_APRS_RX_STOP, 0u, NULL);
    m.A->set_af(APP_AF_MUTE);
    m.A->audio_path(false);
}

const aprs_leaf_ops_t aprs_msg_ops APRS_LEAF_OPS = {
    .enter = msg_enter, .step = msg_step, .leave = msg_leave, .service = NULL
};
