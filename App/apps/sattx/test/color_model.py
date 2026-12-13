#!/usr/bin/env python3
"""Sat TX colour SSTV: sstv() of sattx_app.c transliterated (the tone list it
writes, REG_71 values and cycle durations), then an ideal decoder per mode
(tone -> level, by the standard of each mode) rebuilds the picture.

Checks, for the 7 modes: the VIS, the picture length against the standard,
the per-period length (exact cycles), and the rebuilt RGB picture against the
uploaded one (tools/satpic/satpic.py convert + preview).

  color_model.py [picture] [--save DIR]   (default: a synthetic test card)
"""
import os, sys, struct
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, ".."))
sys.path.insert(0, os.path.join(HERE, "..", "..", "..", "..", "tools", "satpic"))
import gen_modes as gm
import satpic

W, H, PAIR = 320, 240, 960
KB = [0, 0, 0, -88, 454, 0, 256]
KR = [0, 0, 359, -183, 0, 256, 0]
F1500, F2300 = gm.reg71(1500), gm.reg71(2300)

def c_shift(v, s): return v >> s                    # arithmetic, as GCC on int32

def send(mode, blob):
    """[(reg71, cycles)] exactly as sattx_app.c sstv() (after the 50 ms settle)."""
    name, vis, segs, periods, lpp, pre = mode
    out = []
    ms = lambda x: x * 48000
    out += [(gm.reg71(1900), ms(1300)), (gm.reg71(1200), ms(10)), (gm.reg71(1900), ms(300)), (gm.reg71(1200), ms(30))]
    v = gm.vis_byte(vis)
    out += [((gm.reg71(1100) if (v >> i) & 1 else gm.reg71(1300)), ms(30)) for i in range(8)]
    out.append((gm.reg71(1200), ms(30)))
    if pre: out.append((gm.reg71(1200), gm.cycles(pre)))
    rec = [(k if k < 16 else gm.reg71(k), gm.cycles(d)) for k, d in segs]
    for per in range(periods):
        y = per * H // periods
        sel = 0 if lpp == 2 else y & 1
        px = blob[(y >> 1) * PAIR:(y >> 1) * PAIR + PAIR]
        for code, dur in rec:
            if code < gm.ALT:
                if code == gm.RB: code = gm.CB if per & 1 else gm.CR
                yo = W if code == gm.Y1 else sel * W
                base, rem, err = dur // W, dur % W, 0
                for x in range(W):
                    cb = px[2 * W + (x >> 1)] - 128
                    cr = px[2 * W + W // 2 + (x >> 1)] - 128
                    val = (px[yo + x] if code < gm.CR else 128) + c_shift(KB[code] * cb + KR[code] * cr, 8)
                    val = max(0, min(255, val))
                    err += rem; d = base
                    if err >= W: err -= W; d += 1
                    out.append((F1500 + c_shift(val * 8291, 8), d))
                continue
            if code == gm.ALT: code = F2300 if per & 1 else F1500
            out.append((code, dur))
    return out

def level(reg):                                      # tone -> 0..255, as a decoder
    return max(0, min(255, round((reg - F1500) * 255 / (F2300 - F1500))))

def decode(mode, tones):
    """Rebuild RGB lines from the tone list (period structure known)."""
    name, vis, segs, periods, lpp, pre = mode
    i = 4 + 8 + 1 + (1 if pre else 0)
    lines = []
    for per in range(periods):
        sc = {}
        for k, d in segs:
            if k < gm.ALT:
                if k == gm.RB: k = gm.CB if per & 1 else gm.CR
                sc[k] = [level(r) for r, _ in tones[i:i + W]]; i += W
            else:
                i += 1
        def rgb(Y, cb, cr):
            return [tuple(max(0, min(255, round(v))) for v in
                    (Y[x] + 1.402 * (cr[x] - 128), Y[x] - 0.344136 * (cb[x] - 128) - 0.714136 * (cr[x] - 128),
                     Y[x] + 1.772 * (cb[x] - 128))) for x in range(W)]
        if gm.G in sc:
            lines.append(list(zip(sc[gm.R], sc[gm.G], sc[gm.B])))
        elif lpp == 2:
            lines += [rgb(sc[gm.Y], sc[gm.CB], sc[gm.CR]), rgb(sc[gm.Y1], sc[gm.CB], sc[gm.CR])]
        elif gm.CB in sc and gm.CR in sc:
            lines.append(rgb(sc[gm.Y], sc[gm.CB], sc[gm.CR]))
        else:                                            # Robot 36: chroma from the line pair
            lines.append((sc[gm.Y], sc.get(gm.CR), sc.get(gm.CB)))
    if name == "Robot 36":
        out = []
        for n in range(0, len(lines), 2):
            (y0, cr, _), (y1, _, cb) = lines[n], lines[n + 1]
            out += [rgb(y0, cb, cr), rgb(y1, cb, cr)]
        lines = out
    assert i == len(tones), (name, i, len(tones))
    return lines

STD = {"Robot 36": 36.0, "Robot 72": 72.0, "Martin M1": 114.3, "Scottie S1": 109.6,
       "PD90": 89.989, "PD120": 126.103, "PD180": 187.051}

def main():
    from PIL import Image
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    save = sys.argv[sys.argv.index("--save") + 1] if "--save" in sys.argv else None
    if save: args = [a for a in args if a != save]
    if args:
        src = args[0]
    else:
        src = os.path.join(HERE, "card.png")
        im = Image.new("RGB", (320, 240))
        bars = [(255,255,255),(255,255,0),(0,255,255),(0,255,0),(255,0,255),(255,0,0),(0,0,255),(0,0,0)]
        for x in range(320):
            for y in range(240):
                im.putpixel((x, y), bars[x // 40] if y < 160 else (x * 255 // 319,) * 3)
        im.save(src)
    _, blob = satpic.convert(src)
    ref = os.path.join(HERE, "ref.png"); satpic.preview(blob, ref)
    refpx = list(Image.open(ref).getdata())
    bad = 0
    for mode in gm.MODES:
        name, vis, segs, periods, lpp, pre = mode
        tones = send(mode, blob)
        per = sum(gm.cycles(d) for _, d in segs)
        body = sum(d for _, d in tones[13 + (1 if pre else 0):])
        assert body == per * periods, name                   # pixel timing exact per scan
        secs = (sum(d for _, d in tones) - 48000 * 1000) / 48e6   # less the 1 s lead-in
        lines = decode(mode, tones)
        nl = len(lines)
        err = 0
        for r in range(nl):
            # the picture line the radio sent on mode line r (sattx_app.c mapping)
            y = r * H // nl if lpp == 1 else 2 * (((r // 2) * H // periods) >> 1) + (r & 1)
            for x in range(W):
                a, b = lines[r][x], refpx[y * W + x]
                err = max(err, max(abs(a[c] - b[c]) for c in range(3)))
        ok = err <= 6 and abs(secs - STD[name] - 0.91) < 0.6
        bad += not ok
        print(f"{name:10s} {nl:3d} lines {secs:6.1f} s (std {STD[name]} + VIS 0.91)  max RGB error {err:3d}  {'OK' if ok else 'BAD'}")
        if save:
            os.makedirs(save, exist_ok=True)
            im = Image.new("RGB", (W, nl)); im.putdata([p for l in lines for p in l])
            im.save(os.path.join(save, name.replace(" ", "") + ".png"))
    sys.exit(1 if bad else 0)

if __name__ == "__main__":
    main()
