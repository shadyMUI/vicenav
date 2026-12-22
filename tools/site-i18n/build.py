"""Builds the download site pages, one per language, from template.html and strings/<code>.json.

Italian is the site root; the other languages live in their own folder (en/, es/...).
Usage: python tools/site-i18n/build.py
"""
import html
import json
import re
from pathlib import Path

HERE = Path(__file__).parent
PUBLIC = HERE.parent.parent / "download-site" / "public"
SITE = "https://shadymui.github.io/vicenav/"
VERSION = "1.4.0"
SIZE_MB = "58"
SERVICES_URL = "https://github.com/shadyMUI/vicenav#servizi-esterni"
LANGUAGES = {
    "it": "Italiano",
    "en": "English",
    "es": "Español",
    "fr": "Français",
    "de": "Deutsch",
    "pt": "Português",
}


def folder(code: str) -> str:
    return "" if code == "it" else f"{code}/"


def load(code: str) -> dict[str, str]:
    return json.loads((HERE / "strings" / f"{code}.json").read_text(encoding="utf-8"))


def escape(text: str) -> str:
    text = html.escape(text, quote=True).replace("&#x27;", "&#39;")
    text = text.replace("&lt;services&gt;", f'<a href="{SERVICES_URL}">').replace("&lt;/services&gt;", "</a>")
    return text.replace("{version}", VERSION).replace("{size}", SIZE_MB)


def page(template: str, code: str, strings: dict[str, str]) -> str:
    root = "" if code == "it" else "../"
    values = {key: escape(text) for key, text in strings.items()}
    values |= {
        "lang": "pt-BR" if code == "pt" else code,
        "url": SITE + folder(code),
        "root": root,
        "language_name": LANGUAGES[code],
        "alternates": "\n".join(
            [f'<link rel="alternate" hreflang="{c}" href="{SITE}{folder(c)}">' for c in LANGUAGES]
            + [f'<link rel="alternate" hreflang="x-default" href="{SITE}en/">']
        ),
        "language_links": "\n".join(
            f'          <a href="{root + folder(c) or "./"}" lang="{c}" hreflang="{c}" data-lang="{c}"'
            + (' aria-current="page"' if c == code else "")
            + f">{name}</a>"
            for c, name in LANGUAGES.items()
        ),
        # Only the root page picks a language: the links to the other pages always open that language.
        "redirect": (HERE / "redirect.html").read_text(encoding="utf-8").strip() if code == "it" else "",
    }
    text = re.sub(r"\{\{(\w+)\}\}", lambda match: values[match[1]], template)
    return re.sub(r"\n{2,}(?=<link)", "\n", text)


def main() -> None:
    template = (HERE / "template.html").read_text(encoding="utf-8")
    italian = load("it")
    for code in LANGUAGES:
        strings = load(code)
        if strings.keys() != italian.keys():
            raise SystemExit(f"{code}.json: different keys {strings.keys() ^ italian.keys()}")
        target = PUBLIC / folder(code) / "index.html"
        target.parent.mkdir(exist_ok=True)
        target.write_text(page(template, code, strings), encoding="utf-8", newline="\n")
        print(target.relative_to(PUBLIC.parent.parent))


if __name__ == "__main__":
    main()
