"""Shared by gen_assets.py and test/doppler_model.py: orbit constants and the
integer pass model that sattx_app.c implements (same operations, same order)."""
import math
RE = 6371.0
MU = 398600.4418
C = 299792458.0
ALTS = [400, 420, 500, 550, 600, 700, 800, 850]       # km; 420 = ISS
SIN = [round(math.sin(math.radians(d)) * 32768) for d in range(91)]   # Q15, SIN[90] = 32768
R8 = int(RE * 8)
ONE = 1 << 30

def alt_consts(h):
    r = RE + h
    w = math.sqrt(MU / r**3)
    G = r * 1000 * RE * 1000 * w / C
    return dict(km=h, Rr15=round(RE / r * 32768), r8=round(r * 8),
                w30ms=round(w * ONE / 1000), K=round(G * 32768 / 125))

ELS = list(range(5, 91, 5))                            # max elevation choices

def pass_consts(h, emax):
    """cos(lambda0) and the half-pass angle phi_max, both Q30 (asset table)."""
    r = RE + h; E = math.radians(emax)
    lam = math.acos(RE * math.cos(E) / r) - E
    pm = math.acos((RE / r) / math.cos(lam))
    return round(math.cos(lam) * ONE), round(pm * ONE)

def isqrt(n):
    return math.isqrt(max(n, 0))

def asr(v, s): return v >> s          # Python >> is arithmetic like C's on int64

def tdiv(a, b):                        # C division truncates toward zero
    q = abs(a) // abs(b)
    return q if (a >= 0) == (b > 0) else -q

class Pass:
    def __init__(self, a, emax):
        self.a = a
        self.cl30, self.pm30 = pass_consts(a["km"], emax)
        self.T = tdiv(2 * self.pm30, a["w30ms"])          # ms

    def geo(self, t, f10):
        a = self.a
        ph = a["w30ms"] * t - self.pm30
        m = lambda u, v: asr(u * v, 30)
        p2 = m(ph, ph)
        cs = ONE - m(p2, (ONE >> 1) - m(p2, ONE // 24))
        sn = m(ph, ONE - m(p2, ONE // 6 - m(p2, ONE // 120)))
        cg = m(self.cl30, cs)
        rr = (a["r8"] - R8) ** 2 + asr(2 * a["r8"] * R8 * (ONE - cg), 30)
        rho = isqrt(rr)
        F = tdiv(a["K"] * asr(m(self.cl30, sn), 15), rho)
        dop = -asr((f10 >> 12) * F, 18)
        se = tdiv((m(a["r8"], cg) - R8) << 15, rho)
        el = 0
        while el < 90 and SIN[el + 1] <= se: el += 1
        if se < 0: el = -1
        return dop, el, rho

def float_geo(h, emax, t, f_hz):
    r = RE + h; w = math.sqrt(MU / r**3); E = math.radians(emax)
    lam = math.acos(RE * math.cos(E) / r) - E
    pm = math.acos((RE / r) / math.cos(lam))
    ph = w * t / 1000 - pm
    cg = math.cos(lam) * math.cos(ph)
    rho = math.sqrt(r*r + RE*RE - 2*r*RE*cg)
    rdot = r * RE * w * math.cos(lam) * math.sin(ph) / rho * 1000
    el = math.degrees(math.asin((r * cg - RE) / rho))
    return -f_hz * rdot / C, el, 2 * pm / w * 1000
