"""Genera tutte le immagini del sito in download-site/public/{art,img}.

Servono Python con Pillow e Chrome (o Edge): python tools/site-art/build.py
"""
import concurrent.futures as cf
import pathlib, shutil, subprocess, sys, tempfile

from PIL import Image

sys.path.insert(0, str(pathlib.Path(__file__).parent))
import panels
import scene

ROOT = pathlib.Path(__file__).resolve().parents[2]
PUB = ROOT / "download-site/public"
BROWSER = next((p for p in (pathlib.Path(r"C:\Program Files\Google\Chrome\Application\chrome.exe"),
                           pathlib.Path(r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe"),
                           pathlib.Path("/usr/bin/google-chrome"), pathlib.Path("/usr/bin/chromium")) if p.exists()), None)
if BROWSER is None:
    sys.exit("Chrome o Edge non trovato")
SHOTS = pathlib.Path(__file__).parent / "screens"
USED = ("04_navigazione", "12_cerca_vicino", "13_elenco_ristoranti", "14_scheda_luogo", "16_navigazione", "18_offline")
CSS = f'''<meta charset="utf-8"><style>
@font-face{{font-family:Outfit;font-weight:100 900;src:url({(PUB / "fonts/outfit.woff2").as_uri()})}}
@font-face{{font-family:"Sofia Sans Extra Condensed";font-weight:1 1000;src:url({(PUB / "fonts/sofia-sans-extra-condensed.woff2").as_uri()})}}
body{{margin:0;overflow:hidden}}svg{{display:block}}</style>'''
TMP = pathlib.Path(tempfile.mkdtemp(prefix="vicenav-art-"))


def shoot(name, body, w, h):
    page, png = TMP / f"{name}.html", TMP / f"{name}.png"
    page.write_text(CSS + body, encoding="utf-8")
    subprocess.run([str(BROWSER), "--headless=new", "--disable-gpu", "--allow-file-access-from-files",
                    f"--user-data-dir={TMP / ('p_' + name)}", "--default-background-color=00000000", "--hide-scrollbars",
                    f"--window-size={w},{h}", "--timeout=15000", f"--screenshot={png}", page.as_uri()],
                   check=True, capture_output=True, timeout=90)
    return Image.open(png)


# ---------------------------------------------------------------- copertina a riquadri
def cover(pic):
    S = 1400
    # poligono del riquadro, immagine, ritaglio (x, y, larghezza) in pixel dell'immagine
    panels_ = [
        ([(0, 0), (452, 0), (430, 478), (0, 452)], SHOTS / "16_navigazione.png", (0, 38, 540)),
        ([(470, 0), (926, 0), (944, 496), (448, 479)], pic["sunset"], (930, 330, 760)),
        ([(944, 0), (1400, 0), (1400, 470), (962, 497)], pic["station"], (0, 62, 760)),
        ([(0, 470), (429, 496), (452, 900), (0, 930)], pic["beach"], (60, 380, 760)),
        ([(447, 497), (945, 514), (930, 906), (470, 899)], pic["night"], (1430, 300, 900)),
        ([(963, 515), (1400, 488), (1400, 924), (948, 906)], SHOTS / "12_cerca_vicino.png", (0, 560, 540)),
        ([(0, 948), (640, 911), (612, 1400), (0, 1400)], pic["dashboard"], (0, 0, 1280)),
        ([(658, 910), (1010, 918), (1040, 1400), (630, 1400)], pic["sunset"], (1560, 860, 510)),
        ([(1028, 919), (1400, 942), (1400, 1400), (1058, 1400)], SHOTS / "15_satellite.png", (40, 420, 440)),
    ]
    o = [f'<svg xmlns="http://www.w3.org/2000/svg" width="{S}" height="{S}" viewBox="-20 -20 {S + 40} {S + 40}"><rect x="-20" y="-20" width="{S + 40}" height="{S + 40}" fill="#1a0f33"/><defs>']
    for i, (p, _, _) in enumerate(panels_):
        o.append(f'<clipPath id="c{i}"><polygon points="{" ".join(f"{x},{y}" for x, y in p)}"/></clipPath>')
    o.append("</defs>")
    for i, (p, src, (cx, cy, cw)) in enumerate(panels_):
        x0, y0 = min(a for a, _ in p), min(b for _, b in p)
        k = (max(a for a, _ in p) - x0) / cw
        iw, ih = Image.open(src).size
        o.append(f'<g clip-path="url(#c{i})"><image href="{src.as_uri()}" x="{x0 - cx * k}" y="{y0 - cy * k}" width="{iw * k}" height="{ih * k}"/></g>')
    # targa centrale con il nome
    o.append('''<g transform="translate(700 706) rotate(-3)"><polygon points="-372,-150 352,-172 376,150 -350,168" fill="#1a0f33"/>
<polygon points="-354,-134 336,-155 358,134 -333,151" fill="#ff4d9e"/>
<text y="98" font-family="Sofia Sans Extra Condensed" font-weight="900" font-size="318" text-anchor="middle" fill="#fff6cf" textLength="610" lengthAdjust="spacingAndGlyphs">VICENAV</text></g></svg>''')
    return shoot("cover", "".join(o), S, S)


def save(im, path, q, size=None):
    if size:
        im = im.resize((size, round(im.height * size / im.width)), Image.LANCZOS)
    path.parent.mkdir(parents=True, exist_ok=True)
    im.save(path, quality=q, method=6)
    print(f"{path.relative_to(ROOT)}  {im.size}  {path.stat().st_size // 1024} KB")


def main():
    art, W, H = PUB / "art", scene.W, scene.H
    layers = {"back": scene.layer_back(), "mid": scene.layer_mid(), "front": scene.layer_front()}
    jobs = {n: (scene.svg(b), W, H) for n, b in layers.items()}
    jobs |= {n + "-night": (scene.svg(scene.night(b)), W, H) for n, b in layers.items()}
    jobs["mid-portrait"] = (scene.svg(scene.layer_mid(portrait=True)), W, H)
    jobs["beach"] = (scene.svg(panels.beach(), 1000, 1250), 1000, 1250)
    jobs["dashboard"] = (scene.svg(panels.dashboard((SHOTS / "16_navigazione.png").as_uri()), 1280, 980), 1280, 980)
    jobs["station"] = (scene.svg(panels.station(), 1000, 900), 1000, 900)
    with cf.ThreadPoolExecutor(6) as ex:
        im = dict(zip(jobs, ex.map(lambda n: shoot(n, *jobs[n]), jobs)))

    def flat(name, *names):
        b = im[names[0]].convert("RGBA")
        for n in names[1:]:
            b.alpha_composite(im[n].convert("RGBA"))
        b.convert("RGB").save(TMP / f"flat-{name}.png")
        return TMP / f"flat-{name}.png"
    pic = {n: TMP / f"{n}.png" for n in ("beach", "dashboard", "station")}
    pic["sunset"] = flat("sunset", "back", "mid", "front")
    pic["night"] = flat("night", "back-night", "mid-night", "front-night")
    portrait = Image.open(flat("portrait", "back", "mid-portrait")).crop((980, 0, W, H))

    for w in (2400, 1400):
        save(im["back"].convert("RGB"), art / f"back-{w}.webp", 82, w)
        for n in ("mid", "front"):
            save(im[n].convert("RGBA"), art / f"{n}-{w}.webp", 80, w)
        save(Image.open(pic["night"]), art / f"night-{w}.webp", 80, w)
    save(portrait, art / "portrait.webp", 82)
    save(Image.open(pic["beach"]).convert("RGB"), art / "beach.webp", 84)
    save(cover(pic).convert("RGB"), art / "cover.webp", 84)

    # anteprima per i link condivisi
    og = f'''<div style="width:1200px;height:630px;position:relative;overflow:hidden"><img src="{pic["sunset"].as_uri()}" style="position:absolute;width:1200px;bottom:-24px">
<div style="position:absolute;left:160px;top:14px;font:900 212px/1 'Sofia Sans Extra Condensed';letter-spacing:-.01em;color:#fff6cf">VICENAV</div></div>'''
    shoot("og", og, 1200, 630).convert("RGB").save(art / "og.jpg", quality=86)

    for n in USED:
        i = Image.open(SHOTS / f"{n}.png").convert("RGB")
        save(i, PUB / "img" / f"{n}.webp", 86, min(i.width, 720))


if __name__ == "__main__":
    try:
        main()
    finally:
        shutil.rmtree(TMP, ignore_errors=True)
