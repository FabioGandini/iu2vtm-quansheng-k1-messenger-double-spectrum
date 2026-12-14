/* Copyright 2026 Armel F4HWN
 * https://github.com/armel
 *
 * APRS big-slot shell.  The root owns the only event loop; leaves are code
 * banks and process one sample of input at a time.  The large, mutually
 * exclusive work buffers live in one union on app_main's stack, not once per
 * feature in the 4 KiB overlay. */
#ifndef APRS_BIG_APP_H
#define APRS_BIG_APP_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include "../app_api.h"
#include "../aprs_profile.h"
#include "../geonav_handoff.h"

enum {
    APRS_SCREEN_RX = 0u,
    APRS_SCREEN_MSG,
    APRS_SCREEN_TX,
    APRS_SCREEN_EDIT,
    APRS_SCREEN_COUNT
};

/* Code-bank order in the packed image. TRANSPORT is not a screen: the root
 * loads it briefly to build and optionally transmit one frame. */
enum {
    APRS_LEAF_RX = 0u,
    APRS_LEAF_MSG,
    APRS_LEAF_TX,
    APRS_LEAF_TRANSPORT,
    APRS_LEAF_EDIT,
    APRS_LEAF_COUNT
};

enum {
    APRS_ACT_NONE = 0u,
    APRS_ACT_EXIT,
    APRS_ACT_SEND,
    APRS_ACT_RX,
    APRS_ACT_MSG,
    APRS_ACT_TX,
    APRS_ACT_SEND_MSG
};

enum {
    APRS_BUILD_BEACON = 1u,
    APRS_BUILD_MESSAGE,
    APRS_BUILD_ACK
};

enum {
    APRS_TX_RESULT_NONE = 0u,
    APRS_TX_RESULT_SENT,
    APRS_TX_RESULT_FAILED,
    APRS_TX_RESULT_NO_CALL
};

#define APRS_BIG_FRAME_MAX 160u
#define APRS_LEAF_STATE_MAX 48u

typedef union {
    struct {
        app_aprs_frame_t frame;
        geonav_handoff_t target;
    } rx;
    struct {
        uint8_t frame[APRS_BIG_FRAME_MAX];
        app_aprs_tx_job_t job;
        char preview[180];
        uint8_t preview_len;
    } tx;
    struct {
        uint8_t backup[APRS_PROFILE_LEN];
        char custom[APRS_COMMENT_MAX];
    } edit;
} aprs_page_workspace_t;

typedef struct {
    uint8_t profile[APRS_PROFILE_LEN];
    uint8_t config[APRS_TX_CFG_LEN];
} aprs_store_t;

typedef struct {
    char destination[9];
    char text[67];
    uint8_t destination_len;
    uint8_t text_len;
    uint8_t id;              /* 1..99, rendered as two digits */
    uint8_t attempts;        /* successful sends of the pending message, 0..3 */
} aprs_message_draft_t;

/* A single leaf is resident at a time.  Its short-lived state therefore has
 * one shared slot instead of consuming external-flash bytes in every leaf's
 * .bss image.  Four-byte alignment covers all current state structures. */
typedef union {
    uint32_t align;
    uint8_t bytes[APRS_LEAF_STATE_MAX];
} aprs_leaf_state_t;

typedef struct {
    aprs_store_t store;
    aprs_message_draft_t message;
    aprs_page_workspace_t page;
} aprs_workspace_t;

_Static_assert(sizeof(aprs_message_draft_t) == 80u &&
               sizeof(aprs_store_t) == APRS_STORE_LEN &&
               sizeof(aprs_page_workspace_t) == 368u &&
               sizeof(aprs_leaf_state_t) == APRS_LEAF_STATE_MAX &&
               sizeof(aprs_workspace_t) == 572u,
               "APRS big app workspace grew unexpectedly");

extern aprs_leaf_state_t aprs_leaf_state;
#define APRS_LEAF_STATE(type) \
    (*(type *)(void *)aprs_leaf_state.bytes)

/* Every leaf starts with this table at the leaf-window VMA. */
typedef struct {
    void    (*enter)(uint8_t held_key, bool resume);
    uint8_t (*step)(uint8_t key);
    void    (*leave)(void);
    bool    (*service)(void);
} aprs_leaf_ops_t;

#define APRS_LEAF_OPS __attribute__((section(".aprs_ops"), used))
extern aprs_leaf_ops_t aprs_ops;

extern struct aprs_root {
    const app_api_t *A;
    aprs_workspace_t *w;
    char *text;
    uint8_t screen;
    uint8_t return_screen;
    uint8_t previous_key;
    bool running;
    bool nav_locked;

    uint8_t rx_view;
    uint8_t rx_speaker;

    /* Handoff between the TX UI and the short-lived transport leaf. */
    uint8_t tx_len;
    uint8_t tx_level;
    int8_t tx_twist;
    uint8_t tx_interval;
    uint8_t tx_result;       /* APRS_TX_RESULT_* */
    uint8_t tx_view;
    uint8_t tx_symbol;
    uint8_t build_kind;
    uint16_t tx_sent;
} aprs;

void *memcpy(void *dst, const void *src, size_t n);
void *memset(void *dst, int value, size_t n);
char *aprs_puts(char *out, const char *text);
char *aprs_puti(char *out, int32_t value);
void aprs_draw_symbol(uint8_t symbol, uint8_t x, uint8_t page, uint8_t shift);
void aprs_overlay_bottom(const uint8_t *top, uint8_t *bottom);
bool aprs_modem_send(void);

#endif
