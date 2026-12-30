"""Build an archive's HTML viewer, `<archive>/index.html`, in the look of the TV app.

The viewer opens in any browser from the archive's own folder, without a server
or the internet. It takes the titles and small previews from the archive's
current HTML page, and the title pictures, film stills, shapes and turns from
`<archive>/fernseher`, so run prepare_archive.py first.
"""

import base64
import html
import io
import json
import math
import re
import sys
from pathlib import Path

from fontTools import subset
from fontTools.ttLib import TTFont
from fontTools.varLib import instancer
from PIL import Image

from prepare_archive import fresh

ROOT = Path(__file__).resolve().parent.parent
HEROES = 10
PHOTO, FILM = 0, 1


def read_page(archive):
    for name in ("index.html", "medienarchiv.html"):
        path = archive / name
        if path.exists():
            text = path.read_text(encoding="utf-8")
            start = re.search(r"\b(?:const|let|var)\s+data\s*=\s*", text).end()
            data, end = json.JSONDecoder().raw_decode(text, start)
            pictures = re.search(r'<script\b[^>]*\bid="?pictures\b[^>]*>([^<]*)</script>', text)
            return data, text[start:end], pictures[1] if pictures else ""
    sys.exit(f"{archive} has no HTML page")


def font():
    face = TTFont(ROOT / "app/src/main/assets/archivo.ttf")
    face = instancer.instantiateVariableFont(face, {"wdth": 100})
    options = subset.Options(flavor="woff2", layout_features=["*"])
    subsetter = subset.Subsetter(options)
    subsetter.populate(unicodes=[*range(0x20, 0x250), *range(0x2010, 0x2030), 0x20AC, 0x2190, 0x2192, 0x2212, 0xD7])
    subsetter.subset(face)
    out = io.BytesIO()
    subset.save_font(face, out, options)
    return base64.b64encode(out.getvalue()).decode()


def smaller(data, width, quality):
    image = Image.open(io.BytesIO(data)).convert("RGB")
    image.thumbnail((width, width))
    out = io.BytesIO()
    image.save(out, "WEBP", quality=quality, method=5)
    return out.getvalue()


def build_look(source, catalog, pack):
    blocks = []
    length = 0

    def store(data):
        nonlocal length
        text = base64.b64encode(data).decode()
        blocks.append(text)
        length += len(text)
        return [length - len(text), len(text)]

    prepared = {album[0]: album for album in catalog["alben"]}
    covers, items, wide = [], {}, []
    for number, entry in enumerate(source["albums"]):
        album = prepared.get(entry[0])
        if not album:
            covers.append(None)
            continue
        folder, lines = album[0], album[9]
        paths = [line[1][1:] if line[1].startswith("/") else f"{folder}/{line[1]}" for line in lines]
        for path, line in zip(paths, lines, strict=True):
            ratio = round(line[11] / line[12], 2) if line[12] else 1.5
            turn = line[23].get("drehung", 0) if len(line) > 23 else 0
            shape = [ratio, turn]
            if line[0] != PHOTO and line[21]:
                shape.append(store(smaller(pack[line[20] : line[20] + line[21]], 480, 62)))
            items[path] = shape
        if not album[8]:
            covers.append(None)
            continue
        hero = pack[album[7] : album[7] + album[8]]
        line = lines[album[6]]
        quiet = all(other[9] for other in lines)
        covers.append([*store(smaller(hero, 720, 72)), line[14], line[15], paths[album[6]], int(quiet)])
        size = Image.open(io.BytesIO(hero)).size
        if line[0] == PHOTO and not line[9] and size[0] >= 1800 and size[0] / size[1] > 1.3:
            wide.append((line[19] + math.log10(len(lines)) / 4, number, hero))

    # The best title pictures, spread over the years.
    heroes, years = [], set()
    for _, number, hero in sorted(wide, key=lambda w: -w[0]):
        year = source["albums"][number][1]
        if year not in years and len(heroes) < HEROES:
            years.add(year)
            heroes.append([*store(smaller(hero, 1920, 74)), number])
    return {"covers": covers, "heroes": heroes, "items": items}, "".join(blocks)


def main(archive):
    archive = Path(archive).resolve()
    source, data, pictures = read_page(archive)
    catalog = json.loads((archive / "fernseher/katalog.json").read_text(encoding="utf-8"))
    look, large = build_look(source, catalog, (archive / "fernseher/bilder.bin").read_bytes())
    logo = re.findall(r'pathData="([^"]+)"', (ROOT / "app/src/main/res/drawable/ic_foreground.xml").read_text())
    bytes_used = sum(p.stat().st_size for p in archive.glob("*/**/*") if p.is_file() and "fernseher" not in p.parts)
    values = {
        "family": html.escape(source["family"]), "folder": html.escape(archive.name), "size": str(math.ceil(bytes_used / 1e9) + 1),
        "font": font(), "mark": logo[0], "markNow": logo[1], "pictures": pictures, "large": large, "data": data.replace("<", "\\u003c"),
        "look": json.dumps(look, ensure_ascii=False, separators=(",", ":")).replace("<", "\\u003c"),
        "css": (ROOT / "viewer/viewer.css").read_text(encoding="utf-8"),
        "js": (ROOT / "viewer/viewer.js").read_text(encoding="utf-8"),
    }
    page = (ROOT / "viewer/viewer.html").read_text(encoding="utf-8")
    page = re.sub(r"\{\{(\w+)\}\}", lambda match: values[match[1]], page)
    target = archive / "index.html"
    with fresh(target) as file:
        file.write(page.encode())
    print(f"{target}: {len(page) / 1e6:.0f} MB, {len(look['heroes'])} opening pictures")


if __name__ == "__main__":
    main(sys.argv[1])
