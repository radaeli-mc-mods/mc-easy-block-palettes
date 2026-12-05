"""Render the Easy Block Palettes icon as 64x64 pixel art and upscaled copies.

Composition: a ring of eight block faces, one per hue of the color wheel and one
per harmony of the mod, around an isometric amethyst-inspired cube. Textures are
drawn here at 10x10 and only take inspiration from vanilla blocks.

Usage: python render_icon.py <output-dir>
"""
import random
import sys
from pathlib import Path

from PIL import Image

SIZE = 64
OUTLINE = (20, 16, 24, 255)


def hexc(value):
    value = value.lstrip("#")
    return tuple(int(value[i:i + 2], 16) for i in (0, 2, 4)) + (255,)


# Tones per hue: 0 dark, 1 base, 2 light, 3 highlight.
PALETTES = {
    "red": ["#8E2430", "#C93A3A", "#E25B4E", "#F29A8A"],
    "orange": ["#9A4A16", "#D9742A", "#F0954A", "#F8C080"],
    "yellow": ["#A07C14", "#D9B22A", "#EED04A", "#F8E89A"],
    "green": ["#2F6E24", "#4E9E36", "#6CBF4A", "#A6DE7E"],
    "cyan": ["#16706E", "#2A9E9A", "#45C2BC", "#96E6DE"],
    "blue": ["#1E3E8E", "#2E5CC0", "#4A7FD9", "#9AB8F0"],
    "purple": ["#4A2E9A", "#6A48C8", "#8A6AE0", "#BCA6F4"],
    "magenta": ["#8A2468", "#C0408E", "#DB62AE", "#F2A6D4"],
}


def bricks(i, j, rng):
    if j in (4, 9):
        return 3
    if j < 4 and i == 4:
        return 3
    if 4 < j < 9 and i in (0, 7):
        return 3
    if j in (0, 5):
        return 2
    return 0 if rng.random() < 0.15 else 1


def copper(i, j, rng):
    qi, qj = i % 5, j % 5
    if (qi, qj) == (2, 2):
        return 3
    if qi == 4 or qj == 4:
        return 0
    if qi == 0 or qj == 0:
        return 2
    return 1


def hay(i, j, rng):
    if j in (2, 7):
        return 0
    if (i * 3 + j) % 4 == 0:
        return 2
    if (i + j * 2) % 7 == 0:
        return 3
    return 1


def moss(i, j, rng):
    roll = rng.random()
    if roll < 0.18:
        return 0
    if roll < 0.55:
        return 1
    if roll < 0.88:
        return 2
    return 3


def prismarine(i, j, rng):
    if j in (3, 7):
        return 0
    if j < 3 and i == 5:
        return 0
    if 3 < j < 7 and i in (2, 8):
        return 0
    if j > 7 and i == 6:
        return 0
    if j in (0, 4, 8):
        return 2
    return 3 if rng.random() < 0.1 else 1


def lapis(i, j, rng):
    specks = {(1, 1), (2, 1), (6, 2), (7, 3), (3, 5), (8, 6), (1, 7), (5, 8), (6, 8)}
    if (i, j) in specks:
        return 3
    if rng.random() < 0.2:
        return 0
    return 1 if rng.random() < 0.6 else 2


def purpur(i, j, rng):
    if i % 3 == 2 or j % 3 == 2:
        return 0
    return 2 if (i // 3 + j // 3) % 2 == 0 else 1


def cherry(i, j, rng):
    if j % 5 == 4:
        return 0
    if (j < 4 and i == 6) or (j > 4 and i == 2):
        return 0
    if j % 5 == 1 and i % 4 != 3:
        return 2
    if j % 5 == 2 and i in (4, 8):
        return 3
    return 1


# Top-left of each 12x12 tile, clockwise from the top, with hue and texture.
TILES = [
    ((26, 3), "red", bricks),
    ((42, 10), "orange", copper),
    ((49, 26), "yellow", hay),
    ((42, 42), "green", moss),
    ((26, 49), "cyan", prismarine),
    ((10, 42), "blue", lapis),
    ((3, 26), "purple", purpur),
    ((10, 10), "magenta", cherry),
]


def draw_tile(img, origin, hue, texture, rng):
    ox, oy = origin
    tones = [hexc(c) for c in PALETTES[hue]]
    for y in range(12):
        for x in range(12):
            if x in (0, 11) or y in (0, 11):
                img.putpixel((ox + x, oy + y), OUTLINE)
                continue
            i, j = x - 1, y - 1
            tone = texture(i, j, rng)
            if j == 9:
                tone = 0
            img.putpixel((ox + x, oy + y), tones[tone])


def inside(poly, px, py):
    result = False
    for k in range(len(poly)):
        x1, y1 = poly[k]
        x2, y2 = poly[(k + 1) % len(poly)]
        if (y1 > py) != (y2 > py):
            cross = x1 + (py - y1) * (x2 - x1) / (y2 - y1)
            if px < cross:
                result = not result
    return result


CUBE_FACES = {
    "top": [(32, 20), (44, 26), (32, 32), (20, 26)],
    "left": [(20, 26), (32, 32), (32, 44), (20, 38)],
    "right": [(44, 26), (32, 32), (32, 44), (44, 38)],
}
CUBE_TONES = {
    "top": ["#9A72E4", "#B48BEF", "#CDB2F6", "#EADCFC"],
    "left": ["#6E47B8", "#8E63D6", "#A27BE4", "#C3A6F2"],
    "right": ["#3E2878", "#553A9E", "#6B4BB5", "#8A6CCC"],
}


def amethyst(face, x, y):
    # Diagonal facets: bright streaks along one direction, dark ones along the other.
    if face == "top":
        if (x + 2 * y) % 10 == 0:
            return 3
        return 2 if (x + 2 * y) % 10 == 1 else 1
    if face == "left":
        return 2 if (x + y) % 7 == 0 else 1
    return 0 if (y - x) % 7 == 0 else 1


def face_at(px, py):
    for name, poly in CUBE_FACES.items():
        if inside(poly, px, py):
            return name
    return None


def draw_cube(img):
    faces = {}
    for y in range(SIZE):
        for x in range(SIZE):
            name = face_at(x + 0.5, y + 0.5)
            if name:
                faces[(x, y)] = name
    for (x, y), name in faces.items():
        neighbors = [(x + 1, y), (x - 1, y), (x, y + 1), (x, y - 1)]
        if any(n not in faces for n in neighbors):
            img.putpixel((x, y), OUTLINE)
            continue
        tone = amethyst(name, x, y)
        # Light rim along the top face's lower edges, where it meets the sides.
        if name == "top" and any(faces.get(n) != "top" for n in neighbors):
            tone = 3
        img.putpixel((x, y), hexc(CUBE_TONES[name][tone]))


def render():
    rng = random.Random(1907)
    img = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
    for origin, hue, texture in TILES:
        draw_tile(img, origin, hue, texture, rng)
    draw_cube(img)
    return img


def main():
    out = Path(sys.argv[1] if len(sys.argv) > 1 else ".")
    out.mkdir(parents=True, exist_ok=True)
    img = render()
    img.save(out / "icon-64.png")
    for scale in (2, 8):
        size = SIZE * scale
        img.resize((size, size), Image.NEAREST).save(out / f"icon-{size}.png")


if __name__ == "__main__":
    main()
