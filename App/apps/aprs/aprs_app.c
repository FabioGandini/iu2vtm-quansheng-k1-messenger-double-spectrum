/* APRS big-slot root: one loop, no feature loop in a leaf. A/B cycles the
 * three operational screens; BAND opens the modal profile editor. */
#include "aprs_app.h"
#include "aprs_assets.h"

struct aprs_root aprs;
aprs_leaf_state_t aprs_leaf_state;

void *memcpy(void *dst, const void *src, size_t n)
{
    uint8_t *d = dst; const uint8_t *s = src;
    while (n--) *d++ = *s++;
    return dst;
}

void *memset(void *dst, int value, size_t n)
{
    uint8_t *d = dst;
    while (n--) *d++ = (uint8_t)value;
    return dst;
}

char *aprs_puts(char *out, const char *text)
{
    while (*text) *out++ = *text++;
    return out;
}

char *aprs_puti(char *out, int32_t value)
{
    return aprs.A->append_i32(out, value);
}

/* Expand one packed 20x20 monochrome icon directly into three framebuffer
 * pages.  Icons carry no padding: 20 little-endian bits per column, hence
 * exactly 50 bytes. RX/TX use shift 1; Edit uses shift 4 to retain its current
 * vertical placement. The temporary buffer lives on the caller's stack. */
void aprs_draw_symbol(uint8_t symbol, uint8_t x, uint8_t page, uint8_t shift)
{
    uint8_t packed[SYM_PACKED_BYTES];
    const uint16_t offset =
        (uint16_t)(SYM_BITMAPS + (uint16_t)symbol * SYM_PACKED_BYTES);
    aprs.A->asset_read(offset, packed, sizeof packed);

    const uint8_t *input = packed;
    uint32_t bits = 0u;
    uint8_t valid = 0u;
    for (uint8_t column = 0u; column < SYM_W; column++) {
        while (valid < SYM_BITS_PER_COL) {
            bits |= (uint32_t)*input++ << valid;
            valid = (uint8_t)(valid + 8u);
        }
        uint32_t pixels = (bits & 0xFFFFFu) << shift;
        bits >>= SYM_BITS_PER_COL;
        valid = (uint8_t)(valid - SYM_BITS_PER_COL);
        for (uint8_t out = 0u; out < 3u; out++) {
            aprs.A->fb[page + out][x + column] = (uint8_t)pixels;
            pixels >>= 8;
        }
    }
}

/* Complete the two low rows of RX's framed overlay badge.  Keeping this tiny
 * byte loop in the root saves scarce RX-leaf code; the caller has already
 * copied the top columns and passes its page-5 destination. */
void aprs_overlay_bottom(const uint8_t *top, uint8_t *bottom)
{
    for (uint8_t x = 0u; x < RX_OVERLAY_BADGE_LEN; x++)
        bottom[x] = (uint8_t)((bottom[x] & 0xF8u) |
                              ((top[x] | top[x] >> 7) & 3u));
}

static uint8_t screen_leaf(uint8_t screen)
{
    return screen == APRS_SCREEN_EDIT ? APRS_LEAF_EDIT : screen;
}

static bool build_frame(uint8_t kind)
{
    aprs.build_kind = kind;
    aprs.tx_len = 0u;
    return aprs.A->leaf_load(APRS_LEAF_TRANSPORT) && aprs_ops.service &&
           aprs_ops.service();
}

static bool open_screen(uint8_t screen, uint8_t held, bool resume)
{
    if (screen >= APRS_SCREEN_COUNT)
        return false;
    if (screen == APRS_SCREEN_TX && !resume)
        build_frame(APRS_BUILD_BEACON);   /* a bad profile is drawn as NO CALL */
    if (!aprs.A->leaf_load(screen_leaf(screen)))
        return false;
    aprs.screen = screen;
    aprs.nav_locked = false;
    if (aprs_ops.enter) aprs_ops.enter(held, resume);
    return true;
}

static uint8_t next_screen(uint8_t screen)
{
    if (screen == APRS_SCREEN_RX) return APRS_SCREEN_TX;
    if (screen == APRS_SCREEN_TX) return APRS_SCREEN_MSG;
    return APRS_SCREEN_RX;
}

static bool switch_screen(uint8_t screen, uint8_t held)
{
    if (screen == aprs.screen) return true;
    if (aprs_ops.leave) aprs_ops.leave();
    if (screen == APRS_SCREEN_EDIT) aprs.return_screen = aprs.screen;
    return open_screen(screen, held, false);
}

static bool send_frame(uint8_t held)
{
    if (aprs_ops.leave) aprs_ops.leave();
    if (!build_frame(APRS_BUILD_BEACON) || !aprs_modem_send())
        aprs.tx_result = 2u;
    else
        aprs.tx_result = 1u;
    return open_screen(APRS_SCREEN_TX, held, true);
}

static bool send_message(uint8_t held)
{
    if (aprs_ops.leave) aprs_ops.leave();
    aprs.tx_result = APRS_TX_RESULT_FAILED;
    if (!build_frame(APRS_BUILD_MESSAGE)) {
        return open_screen(APRS_SCREEN_MSG, held, true);
    }
    aprs.tx_result = aprs_modem_send() ? APRS_TX_RESULT_SENT : APRS_TX_RESULT_FAILED;
    return open_screen(APRS_SCREEN_MSG, held, true);
}

static bool apply_action(uint8_t action, uint8_t held)
{
    if (action == APRS_ACT_NONE) return true;
    if (action == APRS_ACT_EXIT) return false;
    if (action == APRS_ACT_SEND) return send_frame(held);
    if (action == APRS_ACT_RX) return switch_screen(APRS_SCREEN_RX, held);
    if (action == APRS_ACT_MSG) return switch_screen(APRS_SCREEN_MSG, held);
    if (action == APRS_ACT_TX) return switch_screen(APRS_SCREEN_TX, held);
    if (action == APRS_ACT_SEND_MSG) return send_message(held);
    return false;
}

__attribute__((section(".text.entry"), used))
void app_main(const app_api_t *api)
{
    if (api->api_size < offsetof(app_api_t, aprs_ctl) + sizeof api->aprs_ctl ||
        !api->aprs_ctl || !api->leaf_load)
        return;

    aprs_workspace_t workspace;
    char text[34];
    uint8_t intent = APRS_SCREEN_RX;

    memset(&workspace, 0, sizeof workspace);
    aprs.A = api;
    aprs.w = &workspace;
    aprs.text = text;
    aprs.running = true;
    aprs.return_screen = APRS_SCREEN_COUNT;
    aprs.tx_level = 66u;
    workspace.message.id = 1u;

    /* Asset offset zero points back into this app's profile + TX settings. */
    api->cfg_load((uint8_t *)&workspace.store, sizeof workspace.store);
    if (workspace.store.config[0] == APRS_TX_CFG_MAGIC) {
        aprs.tx_level = workspace.store.config[APRS_TX_CFG_LEVEL];
        aprs.tx_twist = (int8_t)workspace.store.config[APRS_TX_CFG_TWIST];
        aprs.tx_view = workspace.store.config[APRS_TX_CFG_VIEW];
        aprs.tx_interval = workspace.store.config[APRS_TX_CFG_INTERVAL];
    }

    /* A silent launch takes exactly one resident job before touching the UI.
     * The same transport leaf is used by visible transmissions. */
    app_aprs_tx_job_t *const job = &workspace.page.tx.job;
    if (api->aprs_ctl(APP_APRS_TX_JOB, 0u, job) == (int32_t)sizeof(*job)) {
        const uint8_t kind = job->kind == APP_APRS_TX_JOB_BEACON ? APRS_BUILD_BEACON :
                             job->kind == APP_APRS_TX_JOB_ACK ? APRS_BUILD_ACK : 0u;
        bool sent = false;
        if (kind && build_frame(kind) &&
            api->aprs_ctl(APP_APRS_TX_GUARD, 0u, NULL) > 0)
            sent = aprs_modem_send();
        api->aprs_ctl(APP_APRS_TX_DONE, sent ? 1u : 0u, NULL);
        return;
    }

    if (api->handoff_read(&intent, sizeof intent, NULL) < 1 ||
        intent >= APRS_SCREEN_COUNT)
        intent = APRS_SCREEN_RX;

    api->backlight_on();
    aprs.previous_key = api->get_key();
    if (!open_screen(intent, aprs.previous_key, false)) return;

    while (aprs.running) {
        const uint8_t key = api->get_key();
        const bool pressed = key != APP_KEY_INVALID && key != aprs.previous_key;
        if (pressed && !aprs.nav_locked) {
            uint8_t target = APRS_SCREEN_COUNT;
            if (key == APP_KEY_K10_AB && aprs.screen != APRS_SCREEN_EDIT)
                target = next_screen(aprs.screen);
            else if (key == APP_KEY_K10_BAND && aprs.screen != APRS_SCREEN_EDIT)
                target = APRS_SCREEN_EDIT;
            if (target < APRS_SCREEN_COUNT) {
                if (!switch_screen(target, key)) break;
                aprs.previous_key = key;
                api->delay_ms(10u);
                continue;
            }
        }
        aprs.previous_key = key;
        const uint8_t action = aprs_ops.step ? aprs_ops.step(key) : APRS_ACT_EXIT;
        if (!apply_action(action, key)) break;
        api->delay_ms(10u);
    }
    if (aprs_ops.leave) aprs_ops.leave();
}
