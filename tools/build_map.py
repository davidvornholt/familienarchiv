"""Draw the app's three map sheets from Natural Earth data (public domain).

Usage: build_map.py <folder with the Natural Earth zips> <assets folder>
"""

import io
import json
import math
import sys
import zipfile
from pathlib import Path

import numpy as np
import shapefile
from PIL import Image, ImageDraw, ImageFilter

Image.MAX_IMAGE_PIXELS = None
SHEETS = [  # name, west, east, south, north, width in px, line width
    ("welt", -170, 180, -56, 74, 3840, 1),
    ("europa", -28, 44, 27, 68, 3840, 2),
    ("mitte", 4, 16.5, 45.5, 55.5, 3000, 2),
]
SEA = (9, 12, 15)


def mercator(lat):
    return math.degrees(math.log(math.tan(math.pi / 4 + math.radians(lat) / 2)))


def shapes(folder, name):
    with zipfile.ZipFile(folder / f"{name}.zip") as z:
        reader = shapefile.Reader(shp=io.BytesIO(z.read(f"{name}.shp")), dbf=io.BytesIO(z.read(f"{name}.dbf")), shx=io.BytesIO(z.read(f"{name}.shx")))
        return [(s.shape, s.record.as_dict()) for s in reader.iterShapeRecords()]


def main(source, target):
    source, target = Path(source), Path(target)
    land = shapes(source, "ne_10m_land") + shapes(source, "ne_10m_minor_islands")
    lakes = shapes(source, "ne_10m_lakes")
    borders = shapes(source, "ne_10m_admin_0_boundary_lines_land")
    rivers = shapes(source, "ne_10m_rivers_lake_centerlines")
    with zipfile.ZipFile(source / "SR_HR.zip") as z:
        relief = Image.open(io.BytesIO(z.read("SR_HR.tif"))).convert("L")
    index = []
    for name, west, east, south, north, width, line in SHEETS:
        scale = width / (east - west)
        top, height = mercator(north), round((mercator(north) - mercator(south)) * scale)

        def project(point, k=2):
            lat = max(min(point[1], 84), -84)
            return ((point[0] - west) * scale * k, (top - mercator(lat)) * scale * k)

        def parts(shape):
            left, bottom, right, upper = shape.bbox
            if right < west or left > east or upper < south or bottom > north:
                return
            edges = [*shape.parts, len(shape.points)]
            for a, b in zip(edges, edges[1:]):
                yield [project(p) for p in shape.points[a:b]]

        size2 = (width * 2, height * 2)
        mask = Image.new("L", size2, 0)
        draw = ImageDraw.Draw(mask)
        for shape, _ in land:
            for ring in parts(shape):
                if len(ring) > 2:
                    area = sum(x1 * y2 - x2 * y1 for (x1, y1), (x2, y2) in zip(ring, ring[1:]))
                    # Shapefile holes, such as the Caspian Sea, run the other way round.
                    draw.polygon(ring, fill=255 if area > 0 else 0)
        for shape, _ in lakes:
            for ring in parts(shape):
                if len(ring) > 2:
                    draw.polygon(ring, fill=0)
        mask = mask.resize((width, height), Image.LANCZOS)

        lines = Image.new("L", size2, 0)
        draw = ImageDraw.Draw(lines)
        for shape, _ in borders:
            for part in parts(shape):
                draw.line(part, fill=150, width=line * 2)
        if name == "mitte":
            for shape, record in rivers:
                if record.get("scalerank", 9) <= 7:
                    for part in parts(shape):
                        draw.line(part, fill=70, width=2)
        lines = lines.resize((width, height), Image.LANCZOS)

        rows = np.arange(height)
        merc = top - rows / scale
        lat = np.degrees(2 * np.arctan(np.exp(np.radians(merc))) - math.pi / 2)
        step = relief.width / 360
        crop = relief.crop((int((west + 180) * step), 0, int((east + 180) * step), relief.height)).resize((width, relief.height), Image.BICUBIC)
        shade = np.asarray(crop, np.float32)[np.clip(((90 - lat) * step).astype(int), 0, relief.height - 1)]
        shade = np.asarray(Image.fromarray(shade.astype(np.uint8)).filter(ImageFilter.GaussianBlur(1.2)), np.float32) / 255
        tone = np.clip(0.30 + (shade - 0.80) * 1.5, 0.05, 0.62)[..., None]
        ground = tone * np.array([196, 190, 176], np.float32)
        cover = np.asarray(mask, np.float32)[..., None] / 255
        coast = np.asarray(mask.filter(ImageFilter.FIND_EDGES), np.float32)[..., None] / 255
        picture = ground * cover + np.array(SEA, np.float32) * (1 - cover)
        picture += coast * 34
        picture += np.asarray(lines, np.float32)[..., None] / 255 * cover * np.array([120, 112, 96], np.float32)
        sheet = Image.fromarray(np.clip(picture, 0, 255).astype(np.uint8))
        if index:
            # A detailed sheet fades out at its edges into the one below it.
            x, y = np.arange(width), np.arange(height)
            inside = np.minimum(np.minimum(x, width - 1 - x)[None, :], np.minimum(y, height - 1 - y)[:, None])
            sheet.putalpha(Image.fromarray((np.clip(inside / (width * 0.06), 0, 1) * 255).astype(np.uint8)))
        sheet.save(target / f"karte-{name}.webp", quality=82, method=6)
        index.append({"name": name, "west": west, "ost": east, "sued": south, "nord": north, "breite": width, "hoehe": height})
        print(index[-1])
    (target / "karte.json").write_text(json.dumps(index))


if __name__ == "__main__":
    main(*sys.argv[1:3])
