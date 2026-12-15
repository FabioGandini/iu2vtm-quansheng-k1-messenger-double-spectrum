/* Copyright 2026 Armel F4HWN
 * https://github.com/armel
 * Copyright 2026 Johan Denoyer (F4WAT) - https://github.com/jdenoy
 * Derived in part from Armel F4HWN's Broadcast FM app.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. (Apache-2.0)
 *
 * Broadcast Radio scan leaf: one step of the non-blocking manual / auto scan
 * when the settle timer expires. Returns true to request a redraw.
 */

#include "broadcastradio_engine.h"

bool br_tick(void)
{
    if(!g.scanState) return false;
    A->backlight_on();                               /* an active scan keeps the screen awake */
    if(g.scanTimer<=50u) scanStep();
    else g.scanTimer=(uint16_t)(g.scanTimer-50u);
    return true;
}

/* STAR = manual scan, F+STAR = auto scan; both toggle (stop if already running). */
void br_scan(bool autoscan){ if(autoscan) startAuto(); else startManual(+1); }

/* UP/DOWN while scanning: change direction and step at once. */
void br_scan_dir(int8_t dir){ if(g.scanState){ g.scanState=dir; scanTuneNext(); } }
