"""Render an Easy Block Palettes icon from real block textures.

Every block is drawn as a 3D cube, lit like an inventory item: the first one
large in the center, the others in a ring from the top clockwise. Ring blocks
get a small, fixed variation in size, turn and tilt so the wheel feels less
rigid. Textures are read straight from the game and mod jars, so none of them
are stored in this repository.

With --animate, it also writes a looping WebP: the ring turns once clockwise,
starting and ending with the second block at the top, the ring blocks sway
slightly and the center block breathes.

Usage:
  python render_block_icon.py --minecraft-jar <client.jar> --mod-jar <mod.jar> ... --out <file.png>
  python render_block_icon.py ... --out <file.png> --animate <file.webp>
"""
import argparse
import io
import math
import random
import zipfile
from pathlib import Path

import numpy as np
from PIL import Image

# (side texture, top texture or None for the same). The first is the center.
BLOCKS = [
    ("minecraft:block/granite", None),
    ("minecraft:block/soul_sand", None),
    ("minecraft:block/polished_granite", None),
    ("minecraft:block/stripped_jungle_log", "minecraft:block/stripped_jungle_log_top"),
    ("createdeco:block/palettes/bricks/dean/short_dean_bricks", None),
    ("minecraft:block/terracotta", None),
    ("minecraft:block/gray_concrete_powder", None),
    ("minecraft:block/smooth_stone", None),
]

SIZE = 512
SUPERSAMPLE = 4          # render larger, then scale down for smooth edges
CENTER_EDGE = 104        # cube edge length in final px
RING_EDGE = 70
RING_RADIUS = 168
MARGIN = 14              # transparent border kept around the composition
SEED = 7                 # fixed, so every render gives the same wheel

# Per ring block: scale, extra turn around the vertical axis, tilt, radius offset.
SCALE_RANGE = (0.88, 1.06)
YAW_RANGE = 10.0
ROLL_RANGE = 6.0
RADIUS_JITTER = 6.0

# Faces as (name, corner, u axis, v axis) on a unit cube centered at the origin,
# y up, oriented like Minecraft block faces seen from outside.
FACES = [
    ("up", (-0.5, 0.5, -0.5), (1, 0, 0), (0, 0, 1)),
    ("south", (-0.5, 0.5, 0.5), (1, 0, 0), (0, -1, 0)),
    ("east", (0.5, 0.5, 0.5), (0, 0, -1), (0, -1, 0)),
    ("north", (0.5, 0.5, -0.5), (-1, 0, 0), (0, -1, 0)),
    ("west", (-0.5, 0.5, -0.5), (0, 0, 1), (0, -1, 0)),
]
# Animation: one loop is one clockwise turn of the ring.
FRAMES = 180
FRAME_MS = 33
SWAY_YAW = 3.0           # extra turn of each ring block, degrees, during the loop
SWAY_ROLL = 1.5          # extra tilt of each ring block, degrees
SWAY_CYCLES = 2          # sway periods per loop (whole numbers keep the loop seamless)
BREATH = 0.04            # center block grows up to this much
BREATH_CYCLES = 2

SHADE = {"up": 1.0, "south": 0.8, "north": 0.8, "east": 0.6, "west": 0.6}


def load_textures(jars, ids):
    archives = [zipfile.ZipFile(j) for j in jars]
    found = {}
    for tex_id in ids:
        namespace, path = tex_id.split(":")
        entry = f"assets/{namespace}/textures/{path}.png"
        for archive in archives:
            if entry in archive.namelist():
                img = Image.open(io.BytesIO(archive.read(entry))).convert("RGBA")
                # Animated textures stack frames vertically: keep the first.
                found[tex_id] = np.asarray(img.crop((0, 0, img.width, img.width)))
                break
        else:
            raise SystemExit(f"Texture not found in the given jars: {tex_id}")
    return found


def rotation(yaw_deg, pitch_deg, roll_deg):
    y, p, r = (math.radians(a) for a in (yaw_deg, pitch_deg, roll_deg))
    ry = np.array([[math.cos(y), 0, math.sin(y)], [0, 1, 0], [-math.sin(y), 0, math.cos(y)]])
    rx = np.array([[1, 0, 0], [0, math.cos(p), -math.sin(p)], [0, math.sin(p), math.cos(p)]])
    rz = np.array([[math.cos(r), -math.sin(r), 0], [math.sin(r), math.cos(r), 0], [0, 0, 1]])
    return rz @ rx @ ry


def draw_cube(canvas, side_tex, top_tex, center, edge, yaw=0.0, roll=0.0):
    """Draw a textured cube with an orthographic inventory-style view.

    canvas is an RGBA float array; edge is in canvas px. The default view
    shows the top, south (left) and east (right) faces.
    """
    rot = rotation(-45 + yaw, 30, roll)
    height, width = canvas.shape[:2]

    def screen(vec):
        v = rot @ np.asarray(vec, dtype=float)
        return np.array([v[0], -v[1]]) * edge, v[2]

    for name, corner, u_axis, v_axis in FACES:
        normal = np.cross(np.asarray(v_axis, float), np.asarray(u_axis, float))
        if (rot @ normal)[2] <= 0:
            continue
        origin, _ = screen(corner)
        origin = origin + center
        eu, _ = screen(u_axis)
        ev, _ = screen(v_axis)
        quad = np.array([origin, origin + eu, origin + ev, origin + eu + ev])
        x0, y0 = np.floor(quad.min(axis=0)).astype(int)
        x1, y1 = np.ceil(quad.max(axis=0)).astype(int)
        x0, y0, x1, y1 = max(x0, 0), max(y0, 0), min(x1, width), min(y1, height)
        ys, xs = np.mgrid[y0:y1, x0:x1]
        px = xs + 0.5 - origin[0]
        py = ys + 0.5 - origin[1]
        det = eu[0] * ev[1] - eu[1] * ev[0]
        a = (px * ev[1] - py * ev[0]) / det
        b = (eu[0] * py - eu[1] * px) / det
        inside = (a >= 0) & (a < 1) & (b >= 0) & (b < 1)
        tex = top_tex if name == "up" else side_tex
        n = tex.shape[0]
        tu = np.clip((a * n).astype(int), 0, n - 1)
        tv = np.clip((b * n).astype(int), 0, n - 1)
        color = tex[tv, tu].astype(float)
        color[..., :3] *= SHADE[name]
        region = canvas[y0:y1, x0:x1]
        region[inside] = color[inside]


def ring_layout():
    """Fixed per-block variation of the ring, drawn from SEED."""
    rng = random.Random(SEED)
    layout = []
    for _ in BLOCKS[1:]:
        layout.append({
            "radius": RING_RADIUS + rng.uniform(-RADIUS_JITTER, RADIUS_JITTER),
            "edge": RING_EDGE * rng.uniform(*SCALE_RANGE),
            "yaw": rng.uniform(-YAW_RANGE, YAW_RANGE),
            "roll": rng.uniform(-ROLL_RANGE, ROLL_RANGE),
            "phase": rng.uniform(0, 2 * math.pi),
        })
    return layout


def draw_scene(textures, t=0.0):
    """Draw the wheel at loop time t in [0, 1); t = 0 is the still logo."""
    s = SUPERSAMPLE
    big = SIZE * s
    canvas = np.zeros((big, big, 4), dtype=float)
    center = np.array([big / 2, big / 2])
    count = len(BLOCKS) - 1

    for i, ((side_id, top_id), item) in enumerate(zip(BLOCKS[1:], ring_layout())):
        angle = math.radians(-90 + (i / count + t) * 360)
        pos = center + item["radius"] * s * np.array([math.cos(angle), math.sin(angle)])
        wave = 2 * math.pi * SWAY_CYCLES * t + item["phase"]
        yaw = item["yaw"] + SWAY_YAW * (math.sin(wave) - math.sin(item["phase"]))
        roll = item["roll"] + SWAY_ROLL * (math.cos(wave) - math.cos(item["phase"]))
        draw_cube(canvas, textures[side_id], textures[top_id or side_id], pos, item["edge"] * s, yaw, roll)

    breath = 1 + BREATH * (1 - math.cos(2 * math.pi * BREATH_CYCLES * t)) / 2
    side_id, top_id = BLOCKS[0]
    draw_cube(canvas, textures[side_id], textures[top_id or side_id], center, CENTER_EDGE * breath * s)
    return Image.fromarray(np.clip(canvas, 0, 255).astype(np.uint8), "RGBA")


def fit_factor(image):
    box = image.getbbox()
    room = (SIZE - 2 * MARGIN) * SUPERSAMPLE
    return min(room / (box[2] - box[0]), room / (box[3] - box[1]), 1.0)


def render(textures):
    """The still logo: the wheel at t = 0, cropped and centered."""
    s = SUPERSAMPLE
    big = SIZE * s
    image = draw_scene(textures)
    image = image.crop(image.getbbox())
    factor = fit_factor(image)
    image = image.resize((round(image.width * factor), round(image.height * factor)), Image.LANCZOS)
    framed = Image.new("RGBA", (big, big), (0, 0, 0, 0))
    framed.paste(image, ((big - image.width) // 2, (big - image.height) // 2))
    return framed.resize((SIZE, SIZE), Image.LANCZOS)


def render_frames(textures):
    """Animation frames around the fixed wheel center, so nothing drifts."""
    frames = []
    for k in range(FRAMES):
        image = draw_scene(textures, k / FRAMES)
        frames.append(image.resize((SIZE, SIZE), Image.LANCZOS))
    return frames


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--minecraft-jar", required=True)
    parser.add_argument("--mod-jar", action="append", default=[])
    parser.add_argument("--out", required=True, help="PNG file to write, 512x512")
    parser.add_argument("--animate", help="looping WebP file to write, 512x512")
    args = parser.parse_args()

    ids = {tex for pair in BLOCKS for tex in pair if tex}
    textures = load_textures([args.minecraft_jar, *args.mod_jar], ids)
    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    render(textures).save(out)
    if args.animate:
        frames = render_frames(textures)
        frames[0].save(args.animate, save_all=True, append_images=frames[1:], duration=FRAME_MS,
                       loop=0, quality=90, method=4, disposal=2)


if __name__ == "__main__":
    main()
