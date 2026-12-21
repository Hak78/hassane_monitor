#!/usr/bin/env python3
"""Generate radar launcher icons (no binary assets stored in repo)."""
import math, os
from PIL import Image, ImageDraw

SIZES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
ROOT = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "res")

def draw(size):
    s = size * 4
    img = Image.new("RGBA", (s, s), (4, 26, 18, 255))
    d = ImageDraw.Draw(img, "RGBA")
    c = s / 2
    for r in (0.46, 0.34, 0.22, 0.10):
        d.ellipse([c - r*s, c - r*s, c + r*s, c + r*s], outline=(0, 255, 150, 255), width=max(2, s//64))
    d.line([c, c - 0.46*s, c, c + 0.46*s], fill=(0, 200, 120, 180), width=max(2, s//96))
    d.line([c - 0.46*s, c, c + 0.46*s, c], fill=(0, 200, 120, 180), width=max(2, s//96))
    # sweep wedge
    d.pieslice([c - 0.46*s, c - 0.46*s, c + 0.46*s, c + 0.46*s], start=-90, end=-35, fill=(0, 255, 150, 90))
    # blips
    for ang, rad, col in ((-55, 0.30, (255, 80, 80, 255)), (40, 0.36, (0, 220, 255, 255)), (150, 0.24, (255, 200, 0, 255))):
        x = c + rad*s*math.cos(math.radians(ang)); y = c + rad*s*math.sin(math.radians(ang))
        r = 0.035*s
        d.ellipse([x-r, y-r, x+r, y+r], fill=col)
    r = 0.025*s
    d.ellipse([c-r, c-r, c+r, c+r], fill=(255, 255, 255, 255))
    return img.resize((size, size), Image.LANCZOS)

for name, size in SIZES.items():
    folder = os.path.join(ROOT, "mipmap-" + name)
    os.makedirs(folder, exist_ok=True)
    draw(size).save(os.path.join(folder, "ic_launcher.png"))
print("icons generated")
