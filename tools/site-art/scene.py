"""La strada sul lungomare, disegnata da zero in SVG a livelli. La usa build.py."""
import math, random

W, H = 2400, 1500
VX, VY = 1500, 905          # punto di fuga
F, CAM = 1400, 3.0          # focale (px) e altezza camera (m)
R = random.Random(6)


def P(x, y, z):
    """Da metri (x destra, y alto, z avanti) a pixel."""
    return VX + F * x / z, VY - F * (y - CAM) / z


def pts(ps):
    return " ".join(f"{x:.1f},{y:.1f}" for x, y in ps)


def poly(ps, fill, extra=""):
    return f'<polygon points="{pts(ps)}" fill="{fill}" {extra}/>'


def mix(a, b, t):
    t = max(0, min(1, t))
    a, b = (tuple(int(c[i:i + 2], 16) for i in (1, 3, 5)) for c in (a, b))
    return "#" + "".join(f"{round(p + (q - p) * t):02x}" for p, q in zip(a, b))


HAZE = "#ff9f8a"


def haze(c, z, k=170):
    return mix(c, HAZE, 1 - math.exp(-z / k))


# ------------------------------------------------------------------ palme
def blade(x, y, ang, ln, w, droop):
    """Una fogliolina: lama sottile che ricade."""
    ex = x + math.cos(ang) * ln
    ey = y + math.sin(ang) * ln + droop
    mx = x + math.cos(ang) * ln * .55
    my = y + math.sin(ang) * ln * .55 + droop * .15
    nx, ny = -math.sin(ang) * w, math.cos(ang) * w
    return (f"M{x:.1f} {y:.1f}Q{mx + nx:.1f} {my + ny:.1f} {ex:.1f} {ey:.1f}"
            f"Q{mx - nx:.1f} {my - ny:.1f} {x:.1f} {y:.1f}Z")


def frond(cx, cy, ang, ln, r):
    """Una foglia intera: nervatura curva più foglioline sui due lati."""
    dx, dy = math.cos(ang), math.sin(ang)
    sag = ln * (.10 + .42 * abs(dx)) * r.uniform(.7, 1.2)
    p1 = (cx + dx * ln * .55, cy + dy * ln * .60 - ln * .12)
    p2 = (cx + dx * ln * .98, cy + dy * ln * .72 + sag)
    d = []
    n = max(16, int(ln / 8))
    for i in range(n):
        t = .1 + .9 * i / (n - 1)
        x = (1 - t) ** 2 * cx + 2 * (1 - t) * t * p1[0] + t * t * p2[0]
        y = (1 - t) ** 2 * cy + 2 * (1 - t) * t * p1[1] + t * t * p2[1]
        tx = 2 * (1 - t) * (p1[0] - cx) + 2 * t * (p2[0] - p1[0])
        ty = 2 * (1 - t) * (p1[1] - cy) + 2 * t * (p2[1] - p1[1])
        a = math.atan2(ty, tx)
        bl = ln * .33 * math.sin(math.pi * (.16 + .80 * t)) * r.uniform(.8, 1.12)
        for s in (-1, 1):
            aa = a + s * (1.02 - .55 * t) + r.uniform(-.09, .09)
            d.append(blade(x, y, aa, bl, ln * .012, bl * .24))
    rib = (f'M{cx:.1f} {cy:.1f}Q{p1[0]:.1f} {p1[1]:.1f} {p2[0]:.1f} {p2[1]:.1f}')
    return "".join(d), rib


def palm(x, y, h, lean, size, dark, mid, lit, seed, n=17, rings=True):
    r = random.Random(seed)
    tx, ty = x + lean, y - h
    w0, w1 = size * .085, size * .045
    c1 = (x + lean * .1, y - h * .5)
    out = [f'<path d="M{x - w0:.1f} {y:.1f}Q{c1[0] - w1:.1f} {c1[1]:.1f} {tx - w1:.1f} {ty:.1f}'
           f'L{tx + w1:.1f} {ty:.1f}Q{c1[0] + w1 * 1.5:.1f} {c1[1]:.1f} {x + w0:.1f} {y:.1f}Z" fill="{dark}"/>',
           # luce radente sul lato del sole
           f'<path d="M{x + w0 * .55:.1f} {y:.1f}Q{c1[0] + w1 * .8:.1f} {c1[1]:.1f} {tx + w1 * .5:.1f} {ty:.1f}'
           f'L{tx + w1:.1f} {ty:.1f}Q{c1[0] + w1 * 1.5:.1f} {c1[1]:.1f} {x + w0:.1f} {y:.1f}Z" fill="{lit}" opacity=".75"/>']
    if rings:
        k = int(h / (size * .075))
        for i in range(1, k):
            t = i / k
            px = (1 - t) ** 2 * x + 2 * (1 - t) * t * c1[0] + t * t * tx
            py = (1 - t) ** 2 * y + 2 * (1 - t) * t * c1[1] + t * t * ty
            w = w0 + (w1 - w0) * t
            out.append(f'<path d="M{px - w:.1f} {py:.1f}q{w:.1f} {w * .5:.1f} {2 * w:.1f} 0" '
                       f'stroke="{mid}" stroke-width="{size * .008:.1f}" fill="none" opacity=".7"/>')
    fr = []
    for i in range(n):
        a = -math.pi / 2 + (i / (n - 1) - .5) * math.pi * 1.5 + r.uniform(-.1, .1)
        fr.append((a, size * r.uniform(.82, 1.12)))
    order = sorted(fr, key=lambda f: r.random())
    for i, (a, ln) in enumerate(order):
        d, rib = frond(tx, ty, a, ln, r)
        c = [mid, dark, dark, mix(dark, mid, .5)][i % 4]
        if i >= n - 6 and math.cos(a) > .25:
            c = lit
        out.append(f'<path d="{d}" fill="{c}"/><path d="{rib}" stroke="{mix(c, dark, .45)}" '
                   f'stroke-width="{size * .014:.1f}" fill="none" stroke-linecap="round"/>')
    for dx, dy in ((-.05, .03), (.05, .035), (0, .06)):
        out.append(f'<circle cx="{tx + dx * size:.1f}" cy="{ty + dy * size:.1f}" r="{size * .026:.1f}" fill="{dark}"/>')
    return "".join(out)


def bush(x0, x1, y, h, cols, seed, n=60):
    """Siepe di palmette: ventagli di lame."""
    r = random.Random(seed)
    out = []
    for i in range(n):
        x = r.uniform(x0, x1)
        yy = y - r.random() ** 1.6 * h * .55
        s = h * r.uniform(.35, .65)
        d = "".join(blade(x, yy, -math.pi / 2 + (k - 6) * .23 + r.uniform(-.06, .06), s * r.uniform(.8, 1.1),
                          s * .035, s * .10 * abs(k - 6) / 3) for k in range(13))
        out.append((yy, f'<path d="{d}" fill="{cols[int(r.random() * len(cols))]}"/>'))
    out.sort()
    return f'<rect x="{x0}" y="{y - h * .3}" width="{x1 - x0}" height="{h * .3 + 200}" fill="{cols[0]}"/>' + "".join(o for _, o in out)


# ------------------------------------------------------------------ livello 1: cielo, mare, città lontana
def layer_back():
    o = []
    o.append(f'''<defs>
<linearGradient id="sky" x1="0" y1="0" x2="0" y2="1">
<stop offset="0" stop-color="#4b3f86"/><stop offset=".22" stop-color="#7d5aa6"/><stop offset=".42" stop-color="#c26fae"/>
<stop offset=".60" stop-color="#f58aa0"/><stop offset=".78" stop-color="#ffab7e"/><stop offset="1" stop-color="#ffd08a"/></linearGradient>
<radialGradient id="glow"><stop offset="0" stop-color="#fff2c4" stop-opacity=".95"/><stop offset=".18" stop-color="#ffd79a" stop-opacity=".75"/>
<stop offset=".5" stop-color="#ff9f86" stop-opacity=".35"/><stop offset="1" stop-color="#ff8aa0" stop-opacity="0"/></radialGradient>
<linearGradient id="sea" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#ffb58c"/><stop offset=".25" stop-color="#e986a6"/>
<stop offset="1" stop-color="#6d57a6"/></linearGradient>
<filter id="b8"><feGaussianBlur stdDeviation="8"/></filter><filter id="b3"><feGaussianBlur stdDeviation="2.4"/></filter></defs>
<rect width="{W}" height="{H}" fill="url(#sky)"/>''')
    # nuvole: strisce sottili, illuminate da sotto
    r = random.Random(11)
    for _ in range(46):
        y = 120 + 640 * r.random() ** .8
        x = r.uniform(-200, W)
        ln = r.uniform(260, 900) * (1.15 - y / 1100)
        th = r.uniform(5, 26) * (1.2 - y / 1000)
        t = y / 760
        top, low = mix("#8a66b0", "#f79aa2", t), mix("#e58bb4", "#ffd2a0", t)
        def cloud(yy, thk, c, op):
            k = 9
            up = [(x + ln * i / k, yy - thk * math.sin(math.pi * i / k) * r.uniform(.5, 1.2)) for i in range(k + 1)]
            d = f"M{up[0][0]:.0f} {yy:.0f}"
            for i in range(k):
                mxx = (up[i][0] + up[i + 1][0]) / 2
                d += f"Q{up[i][0]:.0f} {up[i][1]:.0f} {mxx:.0f} {(up[i][1] + up[i + 1][1]) / 2:.0f}"
            return f'<path d="{d}L{x + ln:.0f} {yy:.0f}Q{x + ln / 2:.0f} {yy + thk * .45:.0f} {x:.0f} {yy:.0f}Z" fill="{c}" opacity="{op}"/>'
        o.append(cloud(y, th * 1.7, top, .5) + cloud(y + th * .25, th * .8, low, .6))
    sx, sy = VX - 60, VY - 150
    o.append(f'<circle cx="{sx}" cy="{sy}" r="720" fill="url(#glow)"/><circle cx="{sx}" cy="{sy}" r="58" fill="#fff6d2"/>')
    # mare
    o.append(f'<rect x="0" y="{VY - 6}" width="{W}" height="{H - VY}" fill="url(#sea)"/>')
    for _ in range(420):
        t = r.random() ** 1.7
        y = VY - 4 + t * 330
        w = 14 + 150 * t
        x = r.gauss(sx, 330 + 500 * t) if r.random() < .6 else r.uniform(0, 1500)
        o.append(f'<rect x="{x - w / 2:.0f}" y="{y:.1f}" width="{w:.0f}" height="{1.4 + 5 * t:.1f}" rx="2" '
                 f'fill="{r.choice(["#ffe0a8", "#ffc79a", "#ff9fb0", "#8a63ad"])}" opacity="{r.uniform(.25, .75):.2f}"/>')
    # skyline lontano, due piani di foschia
    for base, hmax, col, wins, seed in ((VY - 4, 210, "#f58f98", 0, 3), (VY - 2, 150, "#c9719f", 1, 8)):
        r = random.Random(seed)
        x = 40 if wins else 260
        while x < 1960:
            w = r.uniform(22, 58)
            env = .30 + .70 * math.exp(-((x - (640 if wins else 960)) / 330) ** 2) + .25 * math.exp(-((x - 1250) / 160) ** 2)
            h = hmax * env * r.uniform(.45, 1.05)
            c = mix(col, "#ffb48c", r.random() * .22)
            o.append(f'<rect x="{x:.0f}" y="{base - h:.0f}" width="{w:.0f}" height="{h:.0f}" fill="{c}"/>'
                     f'<rect x="{x + w * .7:.0f}" y="{base - h:.0f}" width="{w * .3:.0f}" height="{h:.0f}" fill="#ffc596" opacity=".5"/>')
            k = r.random()
            if k < .35:
                o.append(f'<rect x="{x + w * .2:.0f}" y="{base - h - 12:.0f}" width="{w * .6:.0f}" height="12" fill="{c}"/>')
            if k < .16:
                o.append(f'<rect x="{x + w * .48:.0f}" y="{base - h - 46:.0f}" width="2.5" height="40" fill="{c}"/>')
            if wins:
                for wy in range(int(base - h + 7), int(base - 8), 9):
                    for wx in range(int(x + 4), int(x + w - 5), 7):
                        if r.random() < .33:
                            o.append(f'<rect x="{wx}" y="{wy}" width="3" height="4" fill="#ffe6a6" opacity=".85"/>')
            x += w + r.uniform(-4, 9)
    # gabbiani
    for bx, by, s in ((980, 470, 20), (1042, 500, 14), (930, 528, 12), (1790, 330, 17), (1100, 452, 10)):
        o.append(f'<path d="M{bx - s} {by - s * .35}Q{bx - s * .45} {by - s * .6} {bx} {by}Q{bx + s * .45} {by - s * .6} {bx + s} {by - s * .35}'
                 f'Q{bx + s * .45} {by - s * .28} {bx} {by + s * .22}Q{bx - s * .45} {by - s * .28} {bx - s} {by - s * .35}Z" fill="#6b4688"/>')
    return "".join(o)


# ------------------------------------------------------------------ livello 2: strada, alberghi, palme in fila
HOTELS = [  # z0, z1, altezza, colore, neon, insegna
    (9, 21, 13.5, "#7b4f96", "#5ce1e6", "HOTEL"),
    (22, 34, 17, "#a3538f", "#ff8ec4", "BAR"),
    (35, 50, 13, "#6f5aa3", "#ffd98a", "MOTEL"),
    (51, 68, 20, "#a8608f", "#5ce1e6", "CLUB"),
    (70, 92, 15, "#8a5c9e", "#ff8ec4", "HOTEL"),
    (95, 130, 22, "#a56a98", "#ffd98a", "CAFE"),
    (134, 190, 18, "#a06a9c", "#ff8ec4", ""),
]
WALL = 11.5


def hotel(z0, z1, ht, col, neon, sign, idx):
    r = random.Random(idx * 7 + 1)
    zc = (z0 + z1) / 2
    c = haze(col, zc)
    sh = haze("#3c2a66", zc)
    glass = haze("#4a3a7c", zc)
    o = []
    q = lambda za, zb, ya, yb, x=WALL: [P(x, ya, za), P(x, yb, za), P(x, yb, zb), P(x, ya, zb)]
    # testata rivolta verso di noi (in ombra) e facciata
    o.append(poly([P(WALL, 0, z0), P(WALL, ht, z0), P(WALL + 16, ht, z0), P(WALL + 16, 0, z0)], sh))
    o.append(poly(q(z0, z1, 0, ht), c))
    # corpo centrale a gradoni, tipico déco
    a, b = zc - (z1 - z0) * .15, zc + (z1 - z0) * .15
    for k, up in enumerate((1.4, 2.6)):
        g = k * (z1 - z0) * .045
        o.append(poly(q(a + g, b - g, ht, ht + up), mix(c, haze("#ffb0a8", zc), .25)))
        o.append(poly([P(WALL, ht, a + g), P(WALL, ht + up, a + g), P(WALL + 4, ht + up, a + g), P(WALL + 4, ht, a + g)], sh))
    fin = (z1 - z0) * .035
    for s in (-1, 0, 1):
        o.append(poly(q(zc + s * fin * 1.7 - fin * .5, zc + s * fin * 1.7 + fin * .5, 4.2, ht + 2.2), haze("#e79ab4", zc)))
    floors = int((ht - 4.2) / 3.1)
    bays = 5
    for f in range(floors):
        y = 4.9 + f * 3.1
        for side in (0, 1):
            za, zb = (z0 + .5, a - .3) if side == 0 else (b + .3, z1 - .5)
            # mensola parasole con filo di neon
            o.append(poly(q(za, zb, y + 1.95, y + 2.25, WALL - .35), haze("#f0a6b8", zc)))
            o.append(poly(q(za, zb, y + 1.86, y + 1.95, WALL - .35), haze(neon, zc, 420)))
            step = (zb - za) / bays
            for i in range(bays):
                wa, wb = za + step * (i + .14), za + step * (i + .86)
                lit = r.random() < .42
                o.append(poly(q(wa, wb, y, y + 1.75), haze("#ffdf9a", zc, 420) if lit else glass))
                if not lit:
                    o.append(poly([P(WALL, y, wa), P(WALL, y + 1.75, wa), P(WALL, y + 1.75, (wa + wb) / 2)], haze("#8d6bb0", zc), 'opacity=".55"'))
    # piano terra: vetrine accese e tenda
    o.append(poly(q(z0 + .6, z1 - .6, .2, 2.9), haze("#ffcf8a", zc, 420)))
    m = 7
    for i in range(m + 1):
        zz = z0 + .6 + (z1 - z0 - 1.2) * i / m
        o.append(poly(q(zz - .12, zz + .12, .2, 2.9), haze("#5a3a78", zc)))
    for i in range(12):
        za = z0 + .4 + (z1 - z0 - .8) * i / 12
        zb = z0 + .4 + (z1 - z0 - .8) * (i + 1) / 12
        o.append(poly([P(WALL, 3.8, za), P(WALL, 3.8, zb), P(WALL - 1.9, 2.9, zb), P(WALL - 1.9, 2.9, za)],
                      haze("#ff7fae" if i % 2 else "#ffe1d6", zc)))
    o.append(poly(q(z0, z1, ht - .35, ht, WALL - .2), haze("#f5b0ba", zc)))
    o.append(poly(q(z0, z1, ht - .55, ht - .38, WALL - .2), haze(neon, zc, 420)))
    # insegna a bandiera, rivolta verso chi guida
    if sign:
        zs = z0 + (z1 - z0) * .12
        s = F / zs
        x1, yt = P(WALL - .3, ht - 1.0, zs)
        w = 1.9 * s
        hh = (len(sign) * 1.55 + .7) * s
        nn = haze(neon, zc, 420)
        o.append(f'<rect x="{x1 - w:.1f}" y="{yt:.1f}" width="{w:.1f}" height="{hh:.1f}" rx="{w * .16:.1f}" fill="{haze("#2b1b52", zc, 260)}" stroke="{nn}" stroke-width="{max(1.2, .11 * s):.1f}"/>')
        for i, ch in enumerate(sign):
            o.append(f'<text x="{x1 - w / 2:.1f}" y="{yt + (1.45 + i * 1.55) * s:.1f}" font-family="Outfit" font-weight="800" '
                     f'font-size="{1.55 * s:.1f}" text-anchor="middle" fill="{mix(nn, "#ffffff", .55)}">{ch}</text>')
    return "".join(o)


def car(cx, by, s):
    """Coupé vista da dietro. s = pixel per metro."""
    X = lambda v: cx + v * s
    Y = lambda v: by - (v - .11 if v > .15 else v) * s   # assetto ribassato
    def p(ps, fill, extra=""):
        return poly([(X(a), Y(b)) for a, b in ps], fill, extra)
    def mir(ps):
        return ps + [(-a, b) for a, b in reversed(ps)]
    o = [f'<ellipse cx="{cx}" cy="{by + .03 * s}" rx="{1.16 * s}" ry="{.13 * s}" fill="#1d1238" opacity=".75"/>']
    o.append(p([(-.6, .03), (-.6, .5), (.6, .5), (.6, .03)], "#1a1034"))
    for sd in (-1, 1):
        o.append(p([(sd * .55, .02), (sd * .55, .5), (sd * .93, .5), (sd * .95, .02)], "#150d2b"))
        o.append(f'<rect x="{X(sd * .75) - .19 * s:.1f}" y="{Y(.06):.1f}" width="{.38 * s:.1f}" height="{.05 * s:.1f}" fill="#2d2148"/>')
    # abitacolo e lunotto
    o.append(p(mir([(-.80, .90), (-.74, 1.02), (-.56, 1.33), (-.40, 1.38)]), "#a48bc4"))
    o.append(p(mir([(-.66, .93), (-.50, 1.27), (-.38, 1.31)]), "#3a2560"))
    o.append(p([(.02, 1.31), (.38, 1.31), (.50, 1.27), (.58, 1.10), (.20, 1.10)], "#ff9e8c", 'opacity=".55"'))
    o.append(p([(-.30, .93), (-.36, 1.16), (-.20, 1.16), (-.16, .93)], "#1d1238", 'opacity=".85"'))
    o.append(p([(.18, .93), (.20, 1.16), (.36, 1.16), (.32, .93)], "#1d1238", 'opacity=".85"'))
    for i in range(5):
        yy = .97 + i * .06
        o.append(f'<path d="M{X(-.60 + i * .025):.1f} {Y(yy):.1f}H{X(.60 - i * .025):.1f}" stroke="#cdb4e6" stroke-width="{.006 * s:.1f}" opacity=".35"/>')
    # carrozzeria
    o.append(f'<path d="M{X(-.99)} {Y(.34)}L{X(-1.0)} {Y(.70)}Q{X(-.98)} {Y(.90)} {X(-.78)} {Y(.95)}L{X(.78)} {Y(.95)}Q{X(.98)} {Y(.90)} {X(1.0)} {Y(.70)}L{X(.99)} {Y(.34)}Q{X(.96)} {Y(.24)} {X(.86)} {Y(.22)}L{X(-.86)} {Y(.22)}Q{X(-.96)} {Y(.24)} {X(-.99)} {Y(.34)}Z" fill="#d8c3e6"/>')
    o.append(f'<path d="M{X(-.97)} {Y(.80)}Q{X(-.94)} {Y(.91)} {X(-.78)} {Y(.95)}L{X(.78)} {Y(.95)}Q{X(.94)} {Y(.91)} {X(.97)} {Y(.80)}L{X(.92)} {Y(.83)}L{X(-.92)} {Y(.83)}Z" fill="#fbe6ee"/>')
    o.append(f'<path d="M{X(.4)} {Y(.95)}L{X(.78)} {Y(.95)}Q{X(.98)} {Y(.90)} {X(1.0)} {Y(.70)}L{X(.995)} {Y(.5)}L{X(.93)} {Y(.74)}Q{X(.88)} {Y(.87)} {X(.4)} {Y(.90)}Z" fill="#ffd3a4"/>')
    # alettone
    o.append(p([(-.90, 1.03), (-.90, 1.10), (.90, 1.10), (.90, 1.03)], "#a48bc4"))
    o.append(p([(-.90, 1.09), (-.88, 1.125), (.88, 1.125), (.90, 1.09)], "#ffb59a"))
    for sd in (-1, 1):
        o.append(p([(sd * .70, .93), (sd * .74, 1.04), (sd * .82, 1.04), (sd * .80, .93)], "#7f66a8"))
    # fascia fanali
    o.append(p([(-.93, .55), (-.93, .78), (.93, .78), (.93, .55)], "#2a1642"))
    for sd in (-1, 1):
        for i in range(3):
            a = sd * (.38 + i * .18)
            b = a + sd * .155
            o.append(p([(a, .585), (a, .745), (b, .745), (b, .585)], "#ff3b57"))
            o.append(p([(a, .665), (a, .735), (b, .735), (b, .665)], "#ff9a86"))
    o.append(p([(-.30, .57), (-.30, .76), (.30, .76), (.30, .57)], "#fff1d8"))
    o.append(f'<text x="{cx}" y="{Y(.605):.1f}" font-family="Sofia Sans Extra Condensed" font-weight="800" font-size="{.175 * s:.1f}" letter-spacing="{.012 * s:.1f}" text-anchor="middle" fill="#5a2a78">VICENAV</text>')
    # paraurti e scarichi
    o.append(p([(-.97, .36), (-.97, .47), (.97, .47), (.97, .36)], "#7f66a8"))
    o.append(p([(-.97, .455), (-.97, .47), (.97, .47), (.97, .455)], "#ffb59a"))
    o.append(p([(-.70, .20), (-.70, .32), (.70, .32), (.70, .20)], "#231440"))
    for a in (-.55, -.42, .42, .55):
        o.append(f'<circle cx="{X(a):.1f}" cy="{Y(.24):.1f}" r="{.048 * s:.1f}" fill="#8f7aa8"/><circle cx="{X(a):.1f}" cy="{Y(.24):.1f}" r="{.03 * s:.1f}" fill="#120a24"/>')
    for sd in (-1, 1):
        o.append(p([(sd * .80, .98), (sd * .98, 1.0), (sd * 1.0, 1.10), (sd * .84, 1.10)], "#a48bc4"))
        o.append(f'<ellipse cx="{X(sd * .66):.1f}" cy="{Y(.66):.1f}" rx="{.62 * s:.1f}" ry="{.3 * s:.1f}" fill="url(#tail)"/>')
    return "".join(o)


ROUTE_X = 1.9


def layer_mid(portrait=False):
    o = ['''<defs><radialGradient id="tail"><stop offset="0" stop-color="#ff4d5e" stop-opacity=".55"/><stop offset="1" stop-color="#ff4d5e" stop-opacity="0"/></radialGradient>
<radialGradient id="head"><stop offset="0" stop-color="#fff3c8" stop-opacity=".9"/><stop offset="1" stop-color="#ffd79a" stop-opacity="0"/></radialGradient>
<linearGradient id="road" gradientUnits="userSpaceOnUse" x1="0" y1="905" x2="0" y2="1500"><stop offset="0" stop-color="#ffb08e"/><stop offset=".07" stop-color="#d9809c"/><stop offset=".25" stop-color="#7d5594"/><stop offset="1" stop-color="#2e2150"/></linearGradient>
<linearGradient id="sand" gradientUnits="userSpaceOnUse" x1="0" y1="905" x2="0" y2="1500"><stop offset="0" stop-color="#ffc09a"/><stop offset=".25" stop-color="#e58ba0"/><stop offset="1" stop-color="#5b3f83"/></linearGradient>
<linearGradient id="walk" gradientUnits="userSpaceOnUse" x1="0" y1="905" x2="0" y2="1500"><stop offset="0" stop-color="#ffc09a"/><stop offset=".25" stop-color="#d487a6"/><stop offset="1" stop-color="#6a4a90"/></linearGradient>
<linearGradient id="rt" gradientUnits="userSpaceOnUse" x1="0" y1="905" x2="0" y2="1400"><stop offset="0" stop-color="#ff6fa8"/><stop offset=".3" stop-color="#ff4d9e"/><stop offset="1" stop-color="#ff3f97"/></linearGradient>
<filter id="gl" x="-50%" y="-50%" width="200%" height="200%"><feGaussianBlur stdDeviation="16"/></filter></defs>''']
    far, near = 900, 5
    strip = lambda a, b, fill, z0=near, z1=far, e="": poly([P(a, 0, z0), P(a, 0, z1), P(b, 0, z1), P(b, 0, z0)], fill, e)
    # spiaggia con riva curva, prato, marciapiedi, strada
    shore = [P(-17 - 2.2 * math.sin(z / 11) - z * .05, 0, z) for z in [5 * 1.07 ** k for k in range(77)]]
    o.append(poly([P(-6, 0, 5)] + shore + [P(-6, 0, 900)], "url(#sand)"))
    foam = " ".join(f"{x:.0f},{y:.0f}" for x, y in shore)
    o.append(f'<polyline points="{foam}" fill="none" stroke="#ffe9d2" stroke-width="6" opacity=".6" stroke-linejoin="round"/>')
    o.append(strip(-8.6, -5.4, "url(#walk)") + strip(5.4, 40, "url(#walk)") + strip(-5.4, 5.4, "url(#road)"))
    for a in (-5.4, 5.25):
        o.append(strip(a, a + .15, "#ffd0b4", e='opacity=".55"'))
    for z in [6 + i * 1.8 for i in range(60)]:
        o.append(poly([P(5.4, 0, z), P(5.4, 0, z + .06), P(WALL, 0, z + .06), P(WALL, 0, z)], "#4a3278", 'opacity=".35"'))
    z = 5
    while z < 260:
        o.append(strip(-.09, .09, "#ffd9a0", z, z + 3, 'opacity=".8"'))
        z += 7.5
    # alberghi, dal più lontano
    for i, h in reversed(list(enumerate(HOTELS))):
        if portrait:
            z0, z1, ht, col, neon, sign = h
            h = (z0, z1, min(ht, 11 if z0 < 30 else 13), col, neon, "" if z0 < 30 or sign == "CLUB" else sign)
        o.append(hotel(*h, i))
    # il percorso di ViceNav, steso sull'asfalto
    def ribbon(w, fill, e=""):
        L, Rr = [], []
        for z in [8.9, 9.5, 10.5, 12, 15, 19, 25, 34, 48, 70, 110, 180, 320]:
            L.append(P(ROUTE_X - w, 0, z)); Rr.append(P(ROUTE_X + w, 0, z))
        return poly(L + Rr[::-1], fill, e)
    o.append(ribbon(1.0, "#ff4d9e", 'filter="url(#gl)" opacity=".7"') + ribbon(.62, "#ffe3f0") + ribbon(.47, "url(#rt)"))
    # traffico che arriva
    for z, x in ((62, -1.9), (34, -2.0), (120, -1.9)):
        s = F / z
        px, py = P(x, 0, z)
        body, dark, glass = haze("#8f5a96", z, 260), haze("#2f1f5a", z, 260), haze("#ffc3a4", z, 260)
        q = lambda ps, c: poly([(px + a * s, py - b * s) for a, b in ps], c)
        o.append(f'<ellipse cx="{px:.1f}" cy="{py:.1f}" rx="{1.1 * s:.1f}" ry="{.14 * s:.1f}" fill="{dark}" opacity=".6"/>'
                 + q([(-.85, 0), (-.85, .4), (.85, .4), (.85, 0)], dark)
                 + q([(-.72, .88), (-.52, 1.36), (.52, 1.36), (.72, .88)], dark)
                 + q([(-.6, .92), (-.45, 1.27), (.45, 1.27), (.6, .92)], glass)
                 + q([(-.92, .22), (-.92, .72), (-.78, .92), (.78, .92), (.92, .72), (.92, .22)], body)
                 + q([(-.4, .42), (-.4, .62), (.4, .62), (.4, .42)], dark) + q([(-.92, .2), (-.92, .32), (.92, .32), (.92, .2)], dark)
                 + "".join(f'<circle cx="{px + d * .65 * s:.1f}" cy="{py - .55 * s:.1f}" r="{.5 * s:.1f}" fill="url(#head)"/><circle cx="{px + d * .65 * s:.1f}" cy="{py - .55 * s:.1f}" r="{.15 * s:.1f}" fill="#fff8dc"/>' for d in (-1, 1)))
    # torretta del bagnino
    z = 30; s = F / z; bx, by = P(-13.5, 0, z)
    c1, c2, c3 = haze("#ff7fae", z), haze("#5ce1e6", z, 130), haze("#4a3278", z)
    o.append(f'<g stroke-linejoin="round">' + "".join(f'<path d="M{bx + d * s:.0f} {by:.0f}L{bx + d * .8 * s:.0f} {by - 1.6 * s:.0f}" stroke="{c3}" stroke-width="{.14 * s:.1f}"/>' for d in (-1.5, -.5, .5, 1.5))
             + f'<rect x="{bx - 1.9 * s:.0f}" y="{by - 1.8 * s:.0f}" width="{3.8 * s:.0f}" height="{.22 * s:.0f}" fill="{c3}"/>'
             f'<rect x="{bx - 1.3 * s:.0f}" y="{by - 3.8 * s:.0f}" width="{2.6 * s:.0f}" height="{2 * s:.0f}" fill="{c1}"/>'
             f'<rect x="{bx + .7 * s:.0f}" y="{by - 3.8 * s:.0f}" width="{.6 * s:.0f}" height="{2 * s:.0f}" fill="#ffd3a4"/>'
             f'<rect x="{bx - .8 * s:.0f}" y="{by - 3.3 * s:.0f}" width="{1.1 * s:.0f}" height="{.8 * s:.0f}" fill="{c3}"/>'
             f'<path d="M{bx - 1.8 * s:.0f} {by - 3.75 * s:.0f}L{bx - 1.2 * s:.0f} {by - 4.6 * s:.0f}H{bx + 1.2 * s:.0f}L{bx + 1.8 * s:.0f} {by - 3.75 * s:.0f}Z" fill="{c2}"/></g>')
    # palme in fila sui due lati, dalla più lontana
    for i, z in enumerate((150, 112, 84, 63, 47, 35)):
        for side in (-7, 7.4):
            if side > 0 and z < 60:
                continue
            s = F / z
            x, y = P(side, 0, z)
            hh = (9.5 + (i * 37 % 5) * .55) * s
            o.append(palm(x, y, hh, (12 if side < 0 else -9) * s * .06, 3.6 * s, haze("#4a2f74", z), haze("#6b4590", z),
                          haze("#e77f98", z), 40 + i * 2 + (side > 0), n=15, rings=z < 60))
    o.append(car(P(ROUTE_X, 0, 8.6)[0], P(0, 0, 8.6)[1], 218))
    return "".join(o)


# ------------------------------------------------------------------ livello 3: primo piano
def layer_front():
    o = [palm(40, 1560, 1090, 70, 385, "#2a1b50", "#4b3179", "#b0568f", 5, n=21)]
    o.append(palm(-120, 1560, 700, 60, 330, "#231645", "#3f2a6c", "#8a4a86", 9, n=19))
    o.append(bush(-80, 620, 1500, 210, ["#231645", "#2f1f58", "#43306f", "#6a3f80"], 4, n=70))
    return "".join(o)


# ------------------------------------------------------------------ versione notturna
KEEP = {"#ff4d9e", "#ff6fa8", "#ff3f97", "#ffe3f0", "#ff3b57", "#ff9a86", "#ff4d5e", "#fff8dc", "#fff3c8", "#fff1d8", "#5a2a78"}


def night(body):
    """Stessa scena dopo il tramonto: toni blu, restano accesi neon, vetrine, fari e percorso."""
    import colorsys, re

    def f(m):
        c = m.group(0).lower()
        if c in KEEP:
            return c
        r, g, b = (int(c[i:i + 2], 16) / 255 for i in (1, 3, 5))
        h, l, s = colorsys.rgb_to_hls(r, g, b)
        warm_light = l > .66 and .07 < h < .17 and s > .6          # finestre e vetrine
        neon = s > .62 and .44 < h < .56                            # neon ciano
        pink_neon = s > .95 and h > .86 and l > .72                 # neon rosa
        if warm_light or neon or pink_neon:
            return c
        # l'arancio e il rosa del tramonto scivolano nel blu-viola
        hue = .69 + (.09 if (h > .85 or h < .12) else 0) * min(1, l)
        l2 = .045 + .40 * l ** 1.7
        r, g, b = colorsys.hls_to_rgb(hue, l2, min(.62, .30 + s * .35))
        return "#%02x%02x%02x" % (round(r * 255), round(g * 255), round(b * 255))
    return re.sub(r"#[0-9a-fA-F]{6}", f, body)


def svg(body, w=W, h=H):
    return f'<svg xmlns="http://www.w3.org/2000/svg" width="{w}" height="{h}" viewBox="0 0 {w} {h}">{body}</svg>'
