"""Scene singole per la copertina: spiaggia dall'alto, cruscotto, distributore di notte."""
import math, random

from scene import blade, frond, mix, palm


def beach(w=1000, h=1250):
    r = random.Random(21)
    o = [f'''<defs><linearGradient id="bs" x1="0" y1="0" x2="1" y2="0"><stop offset="0" stop-color="#2f6f9f"/><stop offset=".5" stop-color="#43b3bd"/><stop offset="1" stop-color="#8fe0d0"/></linearGradient>
<linearGradient id="bd" x1="0" y1="0" x2="1" y2="0"><stop offset="0" stop-color="#e79a94"/><stop offset=".3" stop-color="#ffc79e"/><stop offset="1" stop-color="#ffb08f"/></linearGradient></defs>
<rect width="{w}" height="{h}" fill="url(#bd)"/>''']

    def edge(base, amp, ph):
        return [(base + amp * math.sin(y / 170 + ph) + amp * .4 * math.sin(y / 61 + ph * 2), y) for y in range(-20, h + 41, 20)]
    def area(e, fill, op=1):
        return f'<path d="M-10 -20L{"L".join(f"{x:.0f} {y}" for x, y in e)}L-10 {h + 40}Z" fill="{fill}" opacity="{op}"/>'
    o += [area(edge(452, 26, .4), "#d98891", .8), area(edge(425, 26, .4), "#fff3e2"), area(edge(398, 27, .5), "url(#bs)")]
    for k in range(4):
        e = edge(330 - k * 88, 24 + k * 3, .7 + k * .5)
        o.append(f'<path d="M{"L".join(f"{x:.0f} {y}" for x, y in e)}" fill="none" stroke="#eafff6" stroke-width="{12 - k * 2.4}" opacity="{.75 - k * .16}" stroke-dasharray="{190 + k * 60} {40 + k * 45}" stroke-linecap="round"/>')
    # ombrelloni in file un po' storte, con ombra lunga del tramonto
    pal = [("#ff4d9e", "#fff6e6"), ("#5b3a86", "#ffb3c9"), ("#ffd166", "#fff6e6"), ("#2f8fa0", "#fff6e6")]
    for cx in (575, 740, 900):
        for i in range(8):
            x, y = cx + r.uniform(-16, 16), 70 + i * 160 + (cx % 3) * 34 + r.uniform(-14, 14)
            a, b = pal[int(r.random() * 4)]
            s = r.uniform(46, 56)
            o.append(f'<ellipse cx="{x + 34:.0f}" cy="{y + 26:.0f}" rx="{s * 1.05:.0f}" ry="{s * .9:.0f}" fill="#a0507e" opacity=".38"/>')
            t = r.choice(["#ff7fae", "#7ad3cf", "#fff1d8", "#8a63ad"])
            o.append(f'<g transform="translate({x - 74:.0f} {y + 6:.0f}) rotate({r.uniform(-14, 14):.0f})"><rect x="-17" y="-40" width="34" height="80" rx="4" fill="{t}"/><rect x="-17" y="-26" width="34" height="7" fill="#fff" opacity=".6"/><rect x="-17" y="20" width="34" height="7" fill="#fff" opacity=".6"/></g>')
            for k in range(8):
                a0, a1 = (math.pi / 4 * (k + d) + i for d in (0, 1))
                o.append(f'<path d="M{x:.1f} {y:.1f}L{x + s * math.cos(a0):.1f} {y + s * math.sin(a0):.1f}Q{x + s * .98 * math.cos((a0 + a1) / 2):.1f} {y + s * .98 * math.sin((a0 + a1) / 2):.1f} {x + s * math.cos(a1):.1f} {y + s * math.sin(a1):.1f}Z" fill="{a if k % 2 else b}"/>')
            o.append(f'<circle cx="{x:.0f}" cy="{y:.0f}" r="4" fill="{a}"/>')
    # motoscafo e scia
    o.append('<g transform="translate(150 640) rotate(-12)"><path d="M-30 60L-70 420M30 60L70 420" stroke="#eafff6" stroke-width="12" opacity=".55" stroke-linecap="round"/><path d="M-14 60L0 470L14 60Z" fill="#eafff6" opacity=".55"/>'
             '<path d="M0 -96C34 -50 36 10 32 66H-32C-36 10 -34 -50 0 -96Z" fill="#fff6e6"/><path d="M0 -70C20 -34 22 0 20 20H-20C-22 0 -20 -34 0 -70Z" fill="#ff4d9e"/><rect x="-20" y="24" width="40" height="32" rx="6" fill="#4b3179"/></g>')
    return "".join(o)


def dashboard(shot, w=1280, h=980):
    """Interno dell'auto: volante, strada al tramonto e il telefono con ViceNav (schermata vera)."""
    o = ['''<defs><linearGradient id="ds" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#6a4b9a"/><stop offset=".55" stop-color="#e8779f"/><stop offset="1" stop-color="#ffc48c"/></linearGradient>
<linearGradient id="dr" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#d9809c"/><stop offset="1" stop-color="#4a3278"/></linearGradient>
<clipPath id="ph"><rect x="792" y="236" width="300" height="600" rx="26"/></clipPath></defs>
<rect width="1280" height="980" fill="url(#ds)"/><circle cx="470" cy="330" r="52" fill="#fff6d2"/><circle cx="470" cy="330" r="150" fill="#ffd79a" opacity=".3"/>''']
    r = random.Random(5)
    x = 0
    while x < 1280:
        b = r.uniform(30, 70); t = r.uniform(30, 120)
        o.append(f'<rect x="{x:.0f}" y="{420 - t:.0f}" width="{b:.0f}" height="{t:.0f}" fill="{mix("#c9719f", "#f79a96", r.random())}"/>')
        x += b - 1
    o.append('<path d="M0 420H1280V700H0Z" fill="#b9679c"/><path d="M452 420H488L1000 700H-60Z" fill="url(#dr)"/>'
             '<path d="M468 424H472L486 700H454Z" fill="#ffd9a0" opacity=".8"/><path d="M477 422H481L760 700H640Z" fill="#ffe3f0"/><path d="M478 422H480.500L738 700H662Z" fill="#ff4d9e"/>')
    for px, ph, ps, sd in ((180, 330, 170, 3), (330, 190, 90, 4), (690, 230, 110, 7), (1010, 400, 210, 9)):
        o.append(palm(px, 440 + ps * .35, ph, 14, ps, "#4a2f74", "#6b4590", "#e77f98", sd, n=15))
    # montante, specchietto e plancia
    o.append('<path d="M0 0H1280V44Q640 6 0 60Z" fill="#1c1236"/><path d="M0 0H120L20 620H0Z" fill="#241742"/>'
             '<path d="M600 20H640V74H600Z" fill="#1c1236"/><path d="M470 66H770Q792 66 786 92L772 146Q766 166 744 166H496Q474 166 468 146L454 92Q448 66 470 66Z" fill="#1c1236"/><path d="M482 80H758L746 150H494Z" fill="#e98aa6"/><path d="M482 126L758 118L746 150H494Z" fill="#8a5c9e"/>'
             '<path d="M0 640Q300 560 640 590T1280 610V980H0Z" fill="#2a1b50"/><path d="M0 640Q300 560 640 590T1280 610V632Q960 604 640 612T0 668Z" fill="#b0568f"/>'
             '<path d="M150 700Q340 590 540 690V800H150Z" fill="#150d2b"/>')
    for cx in (262, 430):
        o.append(f'<circle cx="{cx}" cy="742" r="58" fill="#241742" stroke="#ff8ec4" stroke-width="5"/>'
                 + "".join(f'<path d="M{cx + 46 * math.cos(a):.1f} {742 + 46 * math.sin(a):.1f}L{cx + 52 * math.cos(a):.1f} {742 + 52 * math.sin(a):.1f}" stroke="#ffd9a0" stroke-width="3"/>' for a in [math.pi * (.8 + k * .14) for k in range(11)])
                 + f'<path d="M{cx} 742L{cx + 28} 712" stroke="#ff4d9e" stroke-width="6" stroke-linecap="round"/>')
    # volante
    o.append('<g fill="none"><circle cx="340" cy="930" r="300" stroke="#120a24" stroke-width="58"/><path d="M84 772A300 300 0 0 1 596 772" stroke="#a48bc4" stroke-width="10" transform="translate(0 -14)" opacity=".8"/></g>'
             '<path d="M50 900H630V980H50Z" fill="#120a24"/><circle cx="340" cy="930" r="96" fill="#1c1236" stroke="#4b3179" stroke-width="8"/>')
    # telefono sul supporto
    o.append(f'<path d="M900 800H984L1010 980H874Z" fill="#120a24"/><rect x="778" y="222" width="328" height="628" rx="38" fill="#120a24"/><rect x="778" y="222" width="328" height="628" rx="38" fill="none" stroke="#a48bc4" stroke-width="4"/>'
             f'<image href="{shot}" x="792" y="236" width="300" height="602.800" clip-path="url(#ph)" preserveAspectRatio="none"/>')
    return "".join(o)


def station(w=1000, h=900):
    o = ['''<defs><linearGradient id="ns" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#17123a"/><stop offset=".65" stop-color="#4d2a78"/><stop offset="1" stop-color="#a44a8c"/></linearGradient>
<linearGradient id="lg" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#fff0c0" stop-opacity=".55"/><stop offset="1" stop-color="#ffd98a" stop-opacity=".05"/></linearGradient></defs><rect width="1000" height="900" fill="url(#ns)"/>''']
    r = random.Random(2)
    for _ in range(50):
        o.append(f'<circle cx="{r.uniform(0, 1000):.0f}" cy="{r.uniform(0, 330):.0f}" r="{r.uniform(.8, 2.4):.1f}" fill="#ffe9d2" opacity="{r.uniform(.3, .9):.2f}"/>')
    for x, hh, s, sd in ((60, 520, 190, 1), (930, 600, 230, 6), (820, 430, 150, 8)):
        o.append(palm(x, 700, hh, 12, s, "#1b1238", "#2f1f5c", "#5b3580", sd, n=17))
    o.append('<rect y="690" width="1000" height="210" fill="#1a1236"/><path d="M120 700H880L1000 900H0Z" fill="#6a3f80" opacity=".75"/><path d="M250 700H750L820 900H180Z" fill="#ffcf8a" opacity=".22"/>'
             # negozio
             '<rect x="330" y="470" width="420" height="225" fill="#3a2460"/><rect x="350" y="520" width="380" height="160" fill="#ffdf9a"/>'
             + "".join(f'<rect x="{350 + k * 76}" y="520" width="6" height="160" fill="#3a2460"/>' for k in range(6))
             + "".join(f'<rect x="{362 + (k % 5) * 76}" y="{560 + (k // 5) * 44}" width="52" height="20" fill="{["#ff7fae", "#8a63ad", "#5fc4c4"][k % 3]}" opacity=".75"/>' for k in range(10))
             + '<rect x="320" y="486" width="440" height="20" fill="#ff4d9e"/>'
             # pensilina
             '<path d="M170 372H830L880 700H120Z" fill="url(#lg)"/><rect x="236" y="370" width="26" height="330" fill="#d8c3e6"/><rect x="738" y="370" width="26" height="330" fill="#d8c3e6"/>'
             '<path d="M110 296H890V372H110Z" fill="#f4e2ee"/><rect x="110" y="312" width="780" height="14" fill="#ff4d9e"/><rect x="110" y="334" width="780" height="8" fill="#5ce1e6"/><rect x="150" y="372" width="700" height="9" fill="#fff6d2"/>')
    for x in (330, 600):
        o.append(f'<rect x="{x}" y="560" width="74" height="140" rx="8" fill="#ff4d9e"/><rect x="{x + 11}" y="576" width="52" height="34" rx="3" fill="#1a1236"/><rect x="{x + 18}" y="584" width="30" height="7" fill="#5ce1e6"/><rect x="{x}" y="640" width="74" height="10" fill="#fff6e6"/>'
                 f'<path d="M{x + 74} 600Q{x + 112} 610 {x + 100} 680" fill="none" stroke="#120a24" stroke-width="6"/>')
    o.append('<g transform="translate(44 0)"><rect x="60" y="120" width="16" height="580" fill="#d8c3e6"/><rect x="-10" y="110" width="156" height="190" rx="14" fill="#ff4d9e" stroke="#fff6cf" stroke-width="7"/>'
             '<text x="68" y="248" font-family="Sofia Sans Extra Condensed" font-weight="900" font-size="140" text-anchor="middle" fill="#fff6cf">GAS</text></g>')
    return "".join(o)
