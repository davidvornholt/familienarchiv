"""Prepare a family archive for the TV app.

Reads the archive's HTML catalog and its files, and writes `<archive>/fernseher`:

  katalog.json   albums and items in the compact form CatalogReader.kt reads
  bilder.bin     every preview, back to back; the catalog holds offsets
  titelbilder.json  only read: title pictures chosen by hand, as {album folder: path}
  drehungen.json   only read: photos that lie on their side, as {path: degrees clockwise}
  orte.json        only read: the places on the map and their regions; without it there is no map
  hinweis.txt    tells whoever opens the folder what it is for

Everything runs on this computer. Results are cached per file in
~/.cache/familienarchiv, so a second run only looks at files that changed.
"""

import contextlib
import hashlib
import io
import json
import math
import os
import pickle
import re
import subprocess
import sys
import tempfile
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path

import cv2
import numpy as np
from PIL import Image, ImageOps

Image.MAX_IMAGE_PIXELS = None
FORMAT = 1
# Raise a kind's number when its preparation changes.
CACHE_VERSIONS = [4, 5, 4, 4]
CACHE = Path.home() / ".cache/familienarchiv"
THUMB = 540
HERO_WIDTH = 1920
KINDS = {"Foto": 0, "Film": 1, "Ton": 2, "Dokument": 3}

# Albums and items the app never picks by itself, for example for the
# screensaver or a surprise. They stay in their place in the timeline.
QUIET = re.compile(
    r"goodbye|abschied|friedhof|grabst|grabpflege|trauer|todes|beerdigung|beisetzung"
    r"|planschbecken|badewanne|verkäufe|verkaeufe|quoka|abrechnung",
    re.I,
)
NOTE = (
    "Dieser Ordner gehört zur App „Familienarchiv“ für den Fernseher.\r\n"
    "Er enthält Vorschaubilder und das Verzeichnis der Alben.\r\n"
    "Bitte nicht löschen und zusammen mit den Jahresordnern kopieren.\r\n"
)
# Length of the mark at the start of bilder.bin, which the catalog repeats as "stand".
MARK = 16
TOPIC = "Themen der Bildserie vom selben Tag · "


def read_html_catalog(archive):
    for name in ("index.html", "medienarchiv.html"):
        path = archive / name
        if not path.exists():
            continue
        text = path.read_text(encoding="utf-8")
        found = re.search(r"\b(?:const|let|var)\s+data\s*=\s*", text)
        if found:
            return json.JSONDecoder().raw_decode(text, found.end())[0]
    sys.exit(f"{archive} has no HTML catalog")


@contextlib.contextmanager
def fresh(path):
    """Write a new file and put it in place of the old one once it is whole. Never writes through a link."""
    with tempfile.NamedTemporaryFile(dir=path.parent, prefix=f".{path.name}-", delete=False) as file:
        try:
            yield file
            file.flush()
            os.chmod(file.name, 0o644)
            os.replace(file.name, path)
        except BaseException:
            os.unlink(file.name)
            raise


def by_hand(archive, name):
    path = archive / "fernseher" / name
    return json.loads(path.read_text(encoding="utf-8")) if path.exists() else {}


def webp(image, quality):
    out = io.BytesIO()
    image.convert("RGB").save(out, "WEBP", quality=quality, method=4)
    return out.getvalue()


def ambient(small):
    """A dark tone taken from the photo, for the space around it."""
    pixels = np.asarray(small.convert("RGB").resize((24, 24)), np.float32).reshape(-1, 3)
    tone = np.median(pixels, axis=0)
    peak = max(tone.max(), 1)
    tone = tone / peak * 34
    return (int(tone[0]) << 16) | (int(tone[1]) << 8) | int(tone[2])


_detector = None


def analyse(small):
    """Where to look in the picture and how well it stands on its own."""
    global _detector
    rgb = np.asarray(small.convert("RGB"))
    height, width = rgb.shape[:2]
    if _detector is None:
        _detector = cv2.FaceDetectorYN.create(
            str(Path(__file__).with_name("yunet.onnx")), "", (320, 320), 0.75, 0.3, 200
        )
    _detector.setInputSize((width, height))
    _, found = _detector.detect(rgb[:, :, ::-1].copy())
    faces = [] if found is None else [f for f in found if f[3] > height * 0.035]
    gray = cv2.cvtColor(rgb, cv2.COLOR_RGB2GRAY)
    sharp = cv2.Laplacian(cv2.resize(gray, (400, 300)), cv2.CV_64F).var()
    r, g, b = (rgb[:, :, i].astype(np.float32) for i in range(3))
    colour = np.hypot((r - g).std(), ((r + g) / 2 - b).std())
    mean, clipped = gray.mean(), ((gray < 6) | (gray > 250)).mean()
    score = min(sharp / 400, 1) * 26 + min(colour / 55, 1) * 22 + 18 - abs(mean - 122) / 6 - clipped * 45
    if faces:
        weight = np.array([f[2] * f[3] * f[14] for f in faces])
        cx = float(np.average([f[0] + f[2] / 2 for f in faces], weights=weight)) / width
        cy = float(np.average([f[1] + f[3] / 2 for f in faces], weights=weight)) / height
        top = min(f[1] for f in faces) / height
        bottom = max(f[1] + f[3] for f in faces) / height
        largest = max(f[3] for f in faces) / height
        score += 20 + min(len(faces), 5) * 3 - max(0, largest - 0.4) * 60
    else:
        cx, cy, top, bottom = 0.5, 0.46, 1.0, 0.0
    return {
        "focus": [round(min(max(v, 0), 1) * 100) for v in (cx, cy)],
        "faces": len(faces),
        "span": [round(min(max(v, 0), 1) * 100) for v in (top, bottom)],
        "score": round(min(max(score, 0), 99)),
    }


def run(*command):
    return subprocess.run(command, capture_output=True, check=True).stdout


def describe(image):
    small = image.convert("RGB")
    small.thumbnail((THUMB, THUMB), Image.LANCZOS)
    return {"thumb": webp(small, 74), "ambient": ambient(small), **analyse(small)}


def upright(image, turn):
    image = ImageOps.exif_transpose(image)
    return image.rotate(-turn, expand=True) if turn else image


def prepare_photo(path, turn):
    with Image.open(path) as source:
        orientation = source.getexif().get(274, 1)
        width, height = source.size
        source.draft("RGB", (THUMB * 2, THUMB * 2))
        image = upright(source, turn)
        if (orientation in (5, 6, 7, 8)) != (turn in (90, 270)):
            width, height = height, width
        return {"size": [width, height], **describe(image)}


def prepare_film(path, seconds):
    seconds = seconds or float(
        run("ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", path) or 0
    )
    step = max(1.0, seconds / 90)
    square = "scale=trunc(iw*sar/2)*2:ih,setsar=1"
    with tempfile.TemporaryDirectory() as folder:
        subprocess.run(
            ["ffmpeg", "-v", "error", "-threads", "2", "-i", path, "-an", "-vf",
             f"fps=1/{step},{square},scale=-2:'min(180,ih)'", "-q:v", "4", f"{folder}/%04d.jpg"],
            check=True, capture_output=True,
        )
        frames = []
        for file in sorted(Path(folder).glob("*.jpg")):
            with Image.open(file) as frame:
                frames.append(webp(frame, 60))
    return {"seconds": seconds, "step": step, "frames": frames, "square": square}


def without_bars(image):
    """Cut off black bars, which films made from slides and letterboxed films have."""
    gray = np.asarray(image.convert("L"), np.float32)
    box = []
    for lines in (gray, gray.T):
        full = np.flatnonzero((lines > 24).mean(axis=1) > 0.04)
        box.append((int(full[0]), int(full[-1]) + 1) if len(full) else (0, len(lines)))
    (top, bottom), (left, right) = box
    if min(bottom - top, right - left) < 24:
        return image
    trim = max(1, round(image.height / 180)) if (bottom - top, right - left) != gray.shape else 0
    return image.crop((left + trim, top + trim, right - trim, bottom - trim))


def choose_still(path, film):
    """Find the moment that shows the most: people, colour, and no title card or black bars."""
    small = [Image.open(io.BytesIO(data)).convert("RGB") for data in film["frames"]]

    def rate(image):
        inner = without_bars(image)
        share = inner.width * inner.height / (image.width * image.height)
        return analyse(inner)["score"] - 80 * (1 - share) if min(inner.size) > 40 else -200

    best = max(range(len(small)), key=lambda i: rate(small[i])) if small else 0
    choices = []
    with tempfile.TemporaryDirectory() as folder:
        # The strip's pictures lie near multiples of the step, so look around for the very one.
        for n, shift in enumerate((-0.5, -0.25, 0, 0.25, 0.5)):
            still = f"{folder}/{n}.png"
            subprocess.run(
                ["ffmpeg", "-v", "error", "-y", "-ss", str(max(0, (best + shift) * film["step"])), "-i", path,
                 "-frames:v", "1", "-vf", film["square"], still],
                check=False, capture_output=True,
            )
            if os.path.exists(still):
                with Image.open(still) as image:
                    choices.append(image.convert("RGB"))
    if small:
        wanted = np.asarray(small[best], np.float32)
        choices.sort(key=lambda c: np.abs(np.asarray(c.resize(small[best].size), np.float32) - wanted).mean())
    image = choices[0]
    inner = without_bars(image)
    return {"size": list(image.size), **describe(image), "still": webp(inner if min(inner.size) > 100 else image, 90)}


def prepare_film_with_still(path, seconds):
    film = prepare_film(path, seconds)
    return {**film, **choose_still(path, film)}


def prepare_sound(path, seconds):
    raw = np.frombuffer(run("ffmpeg", "-v", "error", "-i", path, "-ac", "1", "-ar", "4000", "-f", "s16le", "-"), np.int16)
    seconds = seconds or len(raw) / 4000
    levels = np.array([np.sqrt(np.mean(part.astype(np.float64) ** 2)) for part in np.array_split(raw, 240)])
    levels = levels / max(levels.max(), 1)
    return {"seconds": seconds, "levels": [round(float(v) ** 0.7 * 99) for v in levels]}


def prepare_document(path):
    with tempfile.TemporaryDirectory() as folder:
        subprocess.run(["pdftoppm", "-r", "80", "-f", "1", "-l", "1", "-png", path, f"{folder}/p"], check=True)
        with Image.open(next(Path(folder).glob("*.png"))) as image:
            pages = int(re.search(rb"Pages:\s+(\d+)", run("pdfinfo", path)).group(1))
            return {"size": list(image.size), "pages": pages, **describe(image)}


def prepare(job):
    root, path, kind, seconds, turn = job
    full = f"{root}/{path}"
    try:
        stat = os.stat(full)
    except OSError as error:
        return path, {"error": str(error)}
    name = f"{CACHE_VERSIONS[kind]}|{full}|{stat.st_size}|{stat.st_mtime_ns}" + (f"|{turn}" if turn else "")
    key = hashlib.sha256(name.encode()).hexdigest()
    cached = CACHE / key[:2] / key
    if cached.exists():
        return path, pickle.loads(cached.read_bytes())
    cv2.setNumThreads(1)
    try:
        result = [
            lambda: prepare_photo(full, turn),
            lambda: prepare_film_with_still(full, seconds),
            lambda: prepare_sound(full, seconds),
            lambda: prepare_document(full),
        ][kind]()
    except Exception as error:  # noqa: BLE001 - one broken file must not end the run
        return path, {"error": f"{type(error).__name__}: {error}"}
    cached.parent.mkdir(parents=True, exist_ok=True)
    cached.write_bytes(pickle.dumps(result))
    return path, result


def prepare_hero(job):
    """Return the large title picture, or nothing if its file broke since the run began."""
    try:
        return draw_hero(*job)
    except Exception as error:  # noqa: BLE001 - one broken file must not end the run
        print("no title picture from", job[0], error)
        return b""


def draw_hero(path, still, turn):
    if still:
        image = Image.open(io.BytesIO(still)).convert("RGB")
    else:
        with Image.open(path) as source:
            image = upright(source, turn).convert("RGB")
    if image.width > HERO_WIDTH:
        image = image.resize((HERO_WIDTH, round(image.height * HERO_WIDTH / image.width)), Image.LANCZOS)
    if image.height > 1600:
        image = image.resize((round(image.width * 1600 / image.height), 1600), Image.LANCZOS)
    return webp(image, 80)


def hero_job(archive, item):
    return f"{archive}/{item['path']}", item.get("still") or (item["thumb"] if item["kind"] else None), item["turn"]


def clean_title(title, album):
    """Return the caption worth showing under the picture, and the slide number."""
    slide = re.match(r"Dia (\d{3})(?: · (.*))?$", title)
    if slide:
        return slide.group(2) or "", int(slide.group(1))
    title = re.sub(r"^Bildserie · ", "", title)
    return ("" if title == album else title), 0


def named(place):
    return re.compile(r"(?<!\w)(?:" + "|".join(map(re.escape, place["namen"])) + r")(?!\w)", re.I)


def find_place(album, gazetteer):
    count = len(album["items"])
    for place in gazetteer:
        pattern = named(place)
        if pattern.search(album["title"]):
            return place["name"]
        if sum(any(pattern.fullmatch(word) for word in item["words"]) for item in album["items"]) > count * 0.6:
            return place["name"]
    return None


def in_travel_order(places, regions):
    """Region by region, and on a short route from west to east within each."""
    ordered = []
    for region in regions:
        route = sorted((p for p in places if p["region"] == region), key=lambda p: (p["lon"], p["name"]))
        better = True
        while better:
            better = False
            for a in range(len(route)):
                for b in range(a + 2, len(route) + 1):
                    other = route[:a] + route[a:b][::-1] + route[b:]
                    if way(other) < way(route) - 1e-9:
                        route, better = other, True
        ordered += route if not route or route[0]["lon"] <= route[-1]["lon"] else route[::-1]
    return ordered


def way(route):
    return sum(
        math.hypot((a["lon"] - b["lon"]) * math.cos(math.radians((a["lat"] + b["lat"]) / 2)), a["lat"] - b["lat"])
        for a, b in zip(route, route[1:])
    )


def pick_hero(album):
    """The picture that fills the screen for an album: wide, large and good."""
    def rate(item):
        width, height = item["size"]
        rating = item["score"] + (0 if width > height else -45) + (0 if width >= 1600 else -25)
        # A face that a 16:9 crop would cut makes a poor background.
        rating -= max(0, item["span"][1] - item["span"][0] - 60) * 0.8 if item["faces"] else 0
        return rating + (12 if item["cover"] else 0) - (30 if item["kind"] else 0)
    seen = [i for i in album["items"] if "size" in i]
    # A quiet picture stands for an album only if there is no other.
    return max([i for i in seen if not i["quiet"]] or seen, key=rate, default=None)


def main(archive, limit):
    archive = Path(archive).resolve()
    source = read_html_catalog(archive)
    # Cameras without a sensor for it don't tell which way up a photo is.
    turns = by_hand(archive, "drehungen.json")
    atlas = by_hand(archive, "orte.json")
    rows = [(album, row) for album in source["albums"] for row in album[7]]
    if limit:
        rows = [(a, r) for a, r in rows if (archive / r[3]).is_file() and (archive / r[3]).stat().st_size < limit]
    jobs = [(str(archive), r[3], KINDS[r[0]], r[7], turns.get(r[3], 0)) for _, r in rows]
    jobs.sort(key=lambda j: j[2] != 1)
    prepared = {}
    with ProcessPoolExecutor(18) as pool:
        for path, result in pool.map(prepare, jobs, chunksize=4):
            prepared[path] = result
            if len(prepared) % 2000 == 0:
                print(f"{len(prepared)} of {len(jobs)}", flush=True)

    gazetteer = atlas.get("orte", [])
    albums = []
    skipped = []
    for entry in source["albums"]:
        folder, year, title, start, end, cover = entry[:6]
        items = []
        for r in entry[7]:
            info = prepared.get(r[3])
            if info is None or "error" in info:
                if info:
                    skipped.append(f"{r[3]}: {info['error']}")
                continue
            caption, slide = clean_title(r[1], title)
            text = r[6] or ""
            topic = text[len(TOPIC):].rstrip(".") if text.startswith(TOPIC) else ""
            items.append({
                **info, "path": r[3], "turn": turns.get(r[3], 0), "kind": KINDS[r[0]], "title": caption, "slide": slide,
                "topic": topic, "text": "" if topic else text, "date": r[2] or "",
                "time": r[10][11:16] if r[10] and r[10][:10] == r[2] else "", "guess": r[15] == "ca",
                "camera": r[9] or "", "words": r[16], "cover": bool(cover) and r[12] == cover,
                "quiet": bool(QUIET.search(" ".join([title, r[1], r[3], text]))),
            })
        if items:
            albums.append({"folder": folder, "year": year, "title": title, "start": start, "end": end, "items": items})

    # Title pictures chosen by hand: {album folder: path of the picture}.
    wishes = by_hand(archive, "titelbilder.json")
    with ProcessPoolExecutor(12) as pool:
        for album in albums:
            wish = wishes.get(album["folder"])
            album["hero"] = next((i for i in album["items"] if i["path"] == wish), None) or pick_hero(album)
        picked = [a for a in albums if a["hero"]]
        heroes = pool.map(prepare_hero, [hero_job(archive, a["hero"]) for a in picked])
        for album, data in zip(picked, heroes, strict=True):
            album["hero_image"] = data

    target = archive / "fernseher"
    if target.is_symlink():
        sys.exit(f"{target} is a link. Its files must lie in the archive itself.")
    target.mkdir(exist_ok=True)
    used = {}
    by_name = {p["name"]: p for p in gazetteer}
    with fresh(target / "bilder.bin") as pack:
        # Room for the mark that ties this file to its catalog.
        pack.write(bytes(MARK))
        content = hashlib.sha256()

        def store(data):
            at = pack.tell()
            pack.write(data)
            content.update(data)
            return [at, len(data)]

        out = []
        for album in albums:
            place = find_place(album, gazetteer)
            if place:
                used[place] = by_name[place]
            lines = []
            for item in album["items"]:
                prefix = album["folder"] + "/"
                path = item["path"][len(prefix):] if item["path"].startswith(prefix) else "/" + item["path"]
                line = [
                    item["kind"], path, item["title"], item["date"], item["time"], int(item["guess"]),
                    item["topic"], item["text"], item["camera"], int(item["quiet"]), item["slide"],
                    *item.get("size", [0, 0]), item.get("ambient", 0x141414), *item.get("focus", [50, 50]),
                    *item.get("span", [100, 0]), item.get("faces", 0), item.get("score", 0),
                    *(store(item["thumb"]) if "thumb" in item else [0, 0]), round(item.get("seconds", 0), 1),
                ]
                extra = {"drehung": item["turn"]} if item["turn"] else {}
                if not place and item["kind"] == 1:
                    spot = next((p for p in gazetteer if named(p).search(item["title"])), None)
                    if spot:
                        extra["ort"] = spot["name"]
                        used[spot["name"]] = spot
                if item.get("frames"):
                    extra["schritt"] = round(item["step"], 3)
                    first = pack.tell()
                    extra["bilder"] = [first, [store(frame)[1] for frame in item["frames"]]]
                if item.get("levels"):
                    extra["pegel"] = item["levels"]
                if item.get("pages"):
                    extra["seiten"] = item["pages"]
                    if len(source.get("pages") or []) == item["pages"] and "handschrift" in " ".join(item["words"]).lower():
                        extra["texte"] = [page[0] for page in source["pages"]]
                lines.append([*line, extra] if extra else line)
            hero = album["hero"]
            out.append([
                album["folder"], album["year"] if album["year"].isdigit() else "", album["title"],
                album["start"] or "", album["end"] or "", place or "",
                album["items"].index(hero) if hero else 0,
                *(store(album["hero_image"]) if hero else [0, 0]), lines,
            ])
        size = pack.tell()
        content.update(json.dumps(out).encode())
        mark = content.digest()[:MARK]
        pack.seek(0)
        pack.write(mark)
    catalog = {
        "format": FORMAT, "familie": source["family"], "groesse": size, "stand": mark.hex(),
        "orte": [[p["name"], p["lon"], p["lat"], p["region"]] for p in in_travel_order(used.values(), atlas.get("regionen", []))], "alben": out,
    }
    text = json.dumps(catalog, ensure_ascii=False, separators=(",", ":"))
    with fresh(target / "katalog.json") as file:
        file.write(text.encode())
    with fresh(target / "hinweis.txt") as file:
        file.write(NOTE.encode())
    print(f"{len(out)} albums, {sum(len(a[-1]) for a in out)} items, catalog {len(text) / 1e6:.1f} MB, pictures {size / 1e6:.0f} MB")
    print("without a place:", ", ".join(a["title"] for a in albums if not find_place(a, gazetteer))[:3000])
    if skipped:
        print(f"{len(skipped)} files could not be read and are missing in the app:", *skipped, sep="\n  ")


if __name__ == "__main__":
    main(sys.argv[1], float(sys.argv[2]) * 1e6 if len(sys.argv) > 2 else 0)
