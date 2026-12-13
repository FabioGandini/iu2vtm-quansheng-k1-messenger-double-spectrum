#ifndef APPS_SAT_PROFILE_H
#define APPS_SAT_PROFILE_H

/* Satellite pass simulator settings: a 16-byte asset block of Sat TX, edited
 * by Sat Set through the configuration proxy (as APRS Edit edits APRS TX).
 * It follows Sat TX's own proxy descriptor (28 bytes) in its assets. */
#define SAT_PROFILE_MAGIC   0x31544153u  /* "SAT1" */
#define SAT_PROFILE_LEN     16u
#define SAT_PROFILE_OFFSET  28u

#define SP_FREQ     4u   /* u32, downlink centre, 10 Hz units              */
#define SP_CONTENT  8u   /* 0 APRS, 1 SSTV, 2 SSTV and APRS in turn       */
#define SP_MODE     9u   /* SSTV mode, index in SAT_MODES                  */
#define SP_EL       10u  /* max elevation index: 5 + 5 * i degrees, 0..17  */
#define SP_ALT      11u  /* orbit index in SAT_ALTS                        */
#define SP_SPEED    12u  /* time scale index in SAT_SPEEDS                 */
#define SP_IVAL     13u  /* pause after each transmission, SAT_IVALS index */
#define SP_POWER    14u  /* 0 USER .. 7 HIGH (tx_power, API level 4)      */
#define SP_LEVEL    15u  /* tone level 10..127                             */

#define SAT_CONTENTS 3u
#define SAT_ELS      18u
#define SAT_ALTS_N   8u   /* 400 420 500 550 600 700 800 850 km           */
#define SAT_SPEEDS   { 1u, 2u, 5u, 10u }
#define SAT_SPEEDS_N 4u
#define SAT_IVALS    { 5u, 10u, 20u, 30u, 60u, 90u, 120u }
#define SAT_IVALS_N  7u
#define SAT_MODES_N  7u   /* Robot 36/72, Martin M1, Scottie S1, PD90/120/180 */

#define SAT_TX_APP_NAME   "Sat TX"
#define SAT_SET_APP_NAME  "Sat Set"
#define SAT_HANDOFF_RETURN 1u

#endif
