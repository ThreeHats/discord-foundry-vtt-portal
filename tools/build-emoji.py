#!/usr/bin/env python3
"""Builds the Discord emoji set for the bot from game-icons.net sources.

Inputs
  tools/icon-picks.txt      the curated list: category|key|icon reference
  <corpus>                  a clone of https://github.com/game-icons/icons

Outputs
  src/main/resources/emoji/manifest.json   key, emoji name, colour, source, credit
  src/main/resources/emoji/png/*.png       128x128 RGBA, ready to upload
  ATTRIBUTION.md                           the CC BY credit for every icon

Usage
  python3 tools/build-emoji.py --corpus /path/to/game-icons [--skip-render]
"""

import argparse
import collections
import json
import os
import re
import subprocess
import sys
import tempfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PICKS = os.path.join(ROOT, "tools", "icon-picks.txt")
OUT_DIR = os.path.join(ROOT, "src", "main", "resources", "emoji")
PNG_DIR = os.path.join(OUT_DIR, "png")
MANIFEST = os.path.join(OUT_DIR, "manifest.json")
ATTRIBUTION = os.path.join(ROOT, "ATTRIBUTION.md")

BACKGROUND_PATH = "M0 0h512v512H0z"
SIZE = 128

# The emoji name prefix per category. Discord permits [a-z0-9_] only.
PREFIX = {
    "condition": "cond", "damage": "dmg", "ability": "abil", "skill": "skill",
    "school": "school", "item": "item", "rarity": "rare", "currency": "coin",
    "die": "die", "activity": "act", "creature": "ctype", "class": "class",
    "ui": "ui", "face": "die",
}

# Mid-tone fills. Every colour must stay legible on the Discord dark theme
# (#313338) and on the light theme (#ffffff). Thus use no near-white and no
# near-black. Keep the lightness between 40% and 70%.
CATEGORY_COLOR = {
    "condition": "#C4703A", "damage": "#B4553A", "ability": "#4E7CB8",
    "skill": "#3E8E7E", "school": "#8A5FBF", "item": "#A9762F",
    "rarity": "#9AA0A6", "currency": "#C2A15A", "die": "#6B7A8F",
    "activity": "#5B6FC4", "creature": "#6E8C3A", "class": "#B04A4A",
    "ui": "#7A8794",
}

# The damage type, the rarity and the coin metal carry their own meaning in
# colour, thus these override the category default.
KEY_COLOR = {
    "damage/acid": "#7CB342", "damage/bludgeoning": "#8D7B68", "damage/cold": "#4FA3C7",
    "damage/fire": "#D2662B", "damage/force": "#B565C9", "damage/healing": "#4CAF7D",
    "damage/lightning": "#D4A017", "damage/necrotic": "#6B5B95", "damage/piercing": "#8D9BA8",
    "damage/poison": "#6AA84F", "damage/psychic": "#C2569B", "damage/radiant": "#D4B03C",
    "damage/slashing": "#A8664A", "damage/temphp": "#57B8C4", "damage/thunder": "#7E8FD4",

    "rarity/common": "#9AA0A6", "rarity/uncommon": "#4EA452", "rarity/rare": "#4A7FD4",
    "rarity/very_rare": "#9B59D0", "rarity/legendary": "#D48A24", "rarity/artifact": "#B5563A",

    "currency/cp": "#B06B3F", "currency/sp": "#A8AEB4", "currency/ep": "#C2A15A",
    "currency/gp": "#D4A82B", "currency/pp": "#C3CBD4",

    "condition/bloodied": "#B03A3A", "condition/dead": "#8D9BA8",
    "condition/poisoned": "#6AA84F", "condition/burning": "#D2662B",
    "condition/frightened": "#8A5FBF", "condition/charmed": "#C2569B",

    "ui/crit": "#D4A017", "ui/fumble": "#B03A3A", "ui/hp": "#B03A3A",
    "ui/advantage": "#4CAF7D", "ui/disadvantage": "#B5563A",
}


def parse_authors(corpus):
    """Maps the corpus folder to the author's display name and licence."""
    text = open(os.path.join(corpus, "license.txt"), encoding="utf-8").read()
    authors = {}
    for line in text.splitlines():
        m = re.match(r"^-\s+([^,]+?)(?:,\s*(\S+))?\s*(?:-\s*(CC0))?\s*$", line.strip())
        if not m:
            continue
        name, url, cc0 = m.group(1).strip(), m.group(2), m.group(3)
        slug = re.sub(r"[^a-z0-9]+", "-", name.lower()).strip("-")
        authors[slug] = {
            "author": name,
            "url": url or "",
            "license": "CC0 1.0" if cc0 else "CC BY 3.0",
        }
    return authors


def author_for(folder, authors):
    """Resolves a corpus folder to its credit. Folder names and display names differ."""
    if folder in authors:
        return authors[folder]
    squashed = folder.replace("-", "")
    for slug, info in authors.items():
        if slug.replace("-", "") == squashed:
            return info
    return None


def load_picks():
    picks = []
    for line in open(PICKS, encoding="utf-8"):
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        category, key, ref = line.split("|")
        picks.append((category, key, ref))
    return picks


def index_corpus(corpus):
    by_base = collections.defaultdict(list)
    every = set()
    for folder in sorted(os.listdir(corpus)):
        d = os.path.join(corpus, folder)
        if not os.path.isdir(d) or folder.startswith("."):
            continue
        for f in os.listdir(d):
            if f.endswith(".svg"):
                rel = f"{folder}/{f[:-4]}"
                by_base[f[:-4]].append(rel)
                every.add(rel)
    return by_base, every


def resolve(ref, by_base, every):
    if "/" in ref:
        return ref if ref in every else None
    hits = by_base.get(ref, [])
    return hits[0] if len(hits) == 1 else None


def recolor(svg_text, color):
    """Drops the opaque background and paints every path in one mid-tone colour."""
    body = re.sub(r'<path[^>]*\bd="%s"[^>]*/>' % re.escape(BACKGROUND_PATH), "", svg_text)
    body = re.sub(r'\bfill="(?!none)[^"]*"', 'fill="%s"' % color, body)
    if "fill=" not in body.split(">", 1)[1]:
        body = body.replace("<path", '<path fill="%s"' % color, 1)
    return body


def render(svg_path, png_path, color):
    svg = open(svg_path, encoding="utf-8").read()
    with tempfile.NamedTemporaryFile("w", suffix=".svg", delete=False, encoding="utf-8") as tmp:
        tmp.write(recolor(svg, color))
        tmp_name = tmp.name
    try:
        subprocess.run(
            ["inkscape", tmp_name, "--export-type=png", "--export-area-page",
             f"--export-width={SIZE}", f"--export-height={SIZE}",
             f"--export-filename={png_path}"],
            check=True, capture_output=True,
        )
    finally:
        os.unlink(tmp_name)


# One numbered face per side of each die. A roll then shows the face that came up,
# instead of a plain number. game-icons.net has a complete face set for the d6 only,
# thus the tool draws these: a plain polygon with the numeral cut out of it. The cut
# shows the Discord background, thus one image reads on the dark theme and on the
# light theme.
FACE_DICE = {"d4": 4, "d6": 6, "d8": 8, "d10": 10, "d12": 12, "d20": 20}
FACE_SLATE = "#6B7A8F"
FACE_MAX = "#D4A017"     # the best face of the die
FACE_MIN = "#B03A3A"     # a 1
FACE_FONTS = [
    "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
    "/usr/share/fonts/truetype/liberation2/LiberationSans-Bold.ttf",
    "/usr/share/fonts/truetype/liberation/LiberationSans-Bold.ttf",
]
FACE_FONTS_NARROW = [
    "/usr/share/fonts/truetype/dejavu/DejaVuSansCondensed-Bold.ttf",
    "/usr/share/fonts/truetype/liberation2/LiberationSansNarrow-Bold.ttf",
] + FACE_FONTS


def _font(paths, size):
    from PIL import ImageFont
    for p in paths:
        if os.path.exists(p):
            return ImageFont.truetype(p, size)
    raise SystemExit("No bold sans font found. Install fonts-dejavu-core, or edit FACE_FONTS.")


def _face_polygon(die, s):
    import math

    def regular(sides, rotation, radius):
        c = s / 2
        r = s * radius
        return [(c + r * math.cos(rotation + 2 * math.pi * i / sides),
                 c + r * math.sin(rotation + 2 * math.pi * i / sides)) for i in range(sides)]

    up = -math.pi / 2
    if die == "d4":  return regular(3, up, 0.50)          # triangle
    if die == "d6":  return regular(4, -math.pi / 4, 0.44)  # square
    if die == "d8":  return regular(4, up, 0.50)          # diamond
    if die == "d12": return regular(5, up, 0.48)          # pentagon
    if die == "d20": return regular(6, up, 0.48)          # hexagon
    # the d10 kite
    return [(s / 2, s * 0.03), (s * 0.95, s * 0.40), (s / 2, s * 0.97), (s * 0.05, s * 0.40)]


def render_face(die, value, color, png_path):
    """Draws one die face: a filled polygon with the numeral cut out of it."""
    from PIL import Image, ImageDraw

    scale = 4                       # draw large, then shrink, for smooth edges
    s = SIZE * scale
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    draw = ImageDraw.Draw(img)
    draw.polygon(_face_polygon(die, s), fill=color)

    text = str(value)
    one_digit = len(text) == 1
    font = _font(FACE_FONTS if one_digit else FACE_FONTS_NARROW,
                 int(s * (0.50 if one_digit else 0.44)))
    box = draw.textbbox((0, 0), text, font=font)
    width, height = box[2] - box[0], box[3] - box[1]
    centre_y = s * 0.56 if die == "d4" else s * 0.50   # a triangle is widest low down
    where = (s / 2 - width / 2 - box[0], centre_y - height / 2 - box[1])

    cut = Image.new("L", (s, s), 0)
    ImageDraw.Draw(cut).text(where, text, font=font, fill=255)
    img.putalpha(Image.composite(Image.new("L", (s, s), 0), img.getchannel("A"), cut))
    img.resize((SIZE, SIZE), Image.LANCZOS).save(png_path)


def face_color(value, sides):
    if value >= sides: return FACE_MAX
    if value == 1:     return FACE_MIN
    return FACE_SLATE


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--corpus", required=True, help="path to a game-icons/icons clone")
    ap.add_argument("--skip-render", action="store_true", help="write the manifest only")
    args = ap.parse_args()

    authors = parse_authors(args.corpus)
    by_base, every = index_corpus(args.corpus)
    picks = load_picks()

    os.makedirs(PNG_DIR, exist_ok=True)
    entries, failures = [], []
    seen_names = {}

    for category, key, ref in picks:
        source = resolve(ref, by_base, every)
        if not source:
            failures.append(f"{category}/{key}: cannot resolve '{ref}'")
            continue
        folder, base = source.split("/")
        credit = author_for(folder, authors)
        if not credit:
            failures.append(f"{category}/{key}: no credit for folder '{folder}'")
            continue

        name = f"{PREFIX[category]}_{key}"
        if len(name) > 32:
            failures.append(f"{category}/{key}: emoji name '{name}' is longer than 32 characters")
            continue
        if name in seen_names:
            failures.append(f"{category}/{key}: emoji name '{name}' is a duplicate")
            continue
        seen_names[name] = True

        color = KEY_COLOR.get(f"{category}/{key}", CATEGORY_COLOR[category])
        png = os.path.join(PNG_DIR, name + ".png")
        if not args.skip_render:
            render(os.path.join(args.corpus, folder, base + ".svg"), png, color)
            size = os.path.getsize(png)
            if size > 256 * 1024:
                failures.append(f"{name}: {size} bytes is over the 256 KiB Discord limit")

        entries.append({
            "key": key, "category": category, "name": name, "color": color,
            "source": source, "title": base.replace("-", " ").title(),
            "author": credit["author"], "license": credit["license"],
            "authorUrl": credit["url"],
        })

    for die, sides in FACE_DICE.items():
        for value in range(1, sides + 1):
            key = f"{die}_{value}"
            name = f"{PREFIX['face']}_{key}"
            if name in seen_names:
                failures.append(f"face/{key}: emoji name '{name}' is a duplicate")
                continue
            seen_names[name] = True
            color = face_color(value, sides)
            png = os.path.join(PNG_DIR, name + ".png")
            if not args.skip_render:
                render_face(die, value, color, png)
                size = os.path.getsize(png)
                if size > 256 * 1024:
                    failures.append(f"{name}: {size} bytes is over the 256 KiB Discord limit")
            entries.append({
                "key": key, "category": "face", "name": name, "color": color,
                "source": "generated", "title": f"{die} showing {value}",
                "author": "", "license": "", "authorUrl": "",
            })

    if failures:
        print("FAILED:", file=sys.stderr)
        for f in failures:
            print("  " + f, file=sys.stderr)
        return 1

    json.dump({"version": 1, "source": "https://game-icons.net", "icons": entries},
              open(MANIFEST, "w", encoding="utf-8"), indent=1)
    write_attribution(entries)
    counts = collections.Counter(e["category"] for e in entries)
    print(f"{len(entries)} icons: " + ", ".join(f"{k}={v}" for k, v in sorted(counts.items())))
    print(f"manifest -> {os.path.relpath(MANIFEST, ROOT)}")
    print(f"png      -> {os.path.relpath(PNG_DIR, ROOT)}")
    print(f"credits  -> {os.path.relpath(ATTRIBUTION, ROOT)}")
    return 0


def write_attribution(entries):
    sourced = [e for e in entries if e["author"]]
    generated = [e for e in entries if not e["author"]]
    by_author = collections.defaultdict(list)
    for e in sourced:
        by_author[(e["author"], e["authorUrl"], e["license"])].append(e)

    lines = [
        "# Icon attribution", "",
        "The bot shows icons as Discord application emojis. Every icon comes from",
        "[game-icons.net](https://game-icons.net).", "",
        "Most are under [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/).",
        "Some are under [CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/),",
        "which asks for no credit.",
        "The list below credits every icon, thus it satisfies both.", "",
        "**Changes made:** each icon is scaled to 128 by 128 pixels, the opaque background is",
        "removed, and the artwork is painted in one flat color. No other change is made.", "",
        f"**Icon count:** {len(sourced)} from game-icons.net, "
        f"plus {len(generated)} drawn by this project.", "",
        "The bot shows this credit in `/help` as well.", "",
    ]
    if generated:
        lines += [
            "## Icons drawn by this project", "",
            f"`tools/build-emoji.py` draws the {len(generated)} numbered die faces: a plain",
            "polygon with the numeral cut out of it. They come from no external set, thus",
            "they need no credit. They are listed here so that the origin of every icon is clear.", "",
            "- `die_d4_1` … `die_d20_20`: one face for each side of the d4, d6, d8, d10, d12 and d20.", "",
        ]
    lines += ["## Icons by author", ""]
    for (author, url, lic), items in sorted(by_author.items()):
        head = f"### {author}"
        if url:
            head += f" (<{url}>)"
        lines += [head, "", f"License: {lic}. {len(items)} " + ("icon." if len(items) == 1 else "icons."), ""]
        for e in sorted(items, key=lambda x: x["name"]):
            lines.append(f"- `{e['name']}`: \"{e['title']}\" ({e['source']})")
        lines.append("")
    open(ATTRIBUTION, "w", encoding="utf-8").write("\n".join(lines))


if __name__ == "__main__":
    sys.exit(main())
