#!/usr/bin/env python3
"""Prizora prism icon: amber beam in, glass prism, spectrum out.

Drawn at 2048px and downscaled for clean anti-aliasing. Produces legacy
mipmap icons (full-bleed dark background), adaptive-icon foregrounds
(transparent, art inside the safe zone) and icon-512.png.
"""
import os
from PIL import Image, ImageDraw, ImageFilter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
S = 2048
BG = (11, 11, 18)


def background(size=S):
    img = Image.new("RGB", (size, size), BG)
    d = ImageDraw.Draw(img)
    # gentle vertical lift toward the top
    for y in range(size):
        t = y / size
        d.line([(0, y), (size, y)],
               fill=(int(20 - 12 * t), int(19 - 11 * t), int(36 - 22 * t)))
    # soft violet / indigo glows behind the prism
    glow = Image.new("RGB", (size, size), (0, 0, 0))
    g = ImageDraw.Draw(glow)
    g.ellipse([size*0.18, size*0.10, size*0.82, size*0.74], fill=(46, 24, 92))
    g.ellipse([size*0.45, size*0.45, size*1.05, size*1.0], fill=(14, 26, 70))
    g.ellipse([-size*0.1, size*0.28, size*0.38, size*0.72], fill=(52, 30, 6))
    glow = glow.filter(ImageFilter.GaussianBlur(size * 0.09))
    from PIL import ImageChops
    return ImageChops.add(img, glow).convert("RGBA")


def beam(layer, p1, p2, color, width, glow_width=None, core=True):
    """A light beam: wide blurred halo, coloured body, near-white core."""
    glow_width = glow_width or width * 4
    halo = Image.new("RGBA", layer.size, (0, 0, 0, 0))
    ImageDraw.Draw(halo).line([p1, p2], fill=color + (150,), width=int(glow_width))
    layer.alpha_composite(halo.filter(ImageFilter.GaussianBlur(S * 0.018)))
    d = ImageDraw.Draw(layer)
    d.line([p1, p2], fill=color + (235,), width=int(width))
    if core:
        c = tuple(min(255, int(v + (255 - v) * 0.72)) for v in color)
        d.line([p1, p2], fill=c + (255,), width=max(3, int(width * 0.38)))


def art(scale=1.0):
    """Prism + beams on a transparent 2048 layer, centred, optionally shrunk."""
    layer = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    cx = cy = S / 2

    def P(x, y):  # design coords (0..2048) -> scaled about the centre
        return (cx + (x - cx) * scale, cy + (y - cy) * scale)

    apex, bl, br = P(1024, 400), P(596, 1560), P(1452, 1560)
    entry = P(788, 1010)    # on the left face
    exit_ = P(1300, 1140)   # on the right face
    w = scale

    # beams first, so the glass sits over their ends
    beam(layer, P(30, 860), entry, (245, 158, 11), 34 * w)          # amber in
    spectrum = [((239, 68, 68), 760), ((245, 158, 11), 930),
                ((250, 204, 21), 1090), ((52, 211, 153), 1250),
                ((99, 102, 241), 1410), ((167, 139, 250), 1560)]
    for color, y in spectrum:
        beam(layer, exit_, P(2020, y), color, 20 * w)

    # glass body: translucent violet, brighter toward the apex
    glass = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glass)
    gd.polygon([apex, bl, br], fill=(124, 93, 250, 62))
    # left facet a touch warmer (amber side), right facet cooler
    mid = P(1024, 1560)
    gd.polygon([apex, bl, mid], fill=(245, 158, 11, 26))
    gd.polygon([apex, mid, br], fill=(99, 102, 241, 46))
    layer.alpha_composite(glass)

    # refracted light inside the prism
    inner = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(inner)
    d.line([entry, exit_], fill=(255, 230, 190, 200), width=int(16 * w))
    for i, (color, _y) in enumerate(spectrum):
        t = i / (len(spectrum) - 1)
        d.line([entry, (exit_[0], exit_[1] + (t - 0.5) * 130 * w)],
               fill=color + (120,), width=int(9 * w))
    layer.alpha_composite(inner.filter(ImageFilter.GaussianBlur(S * 0.004)))

    # edges: violet halo, then a bright indigo-violet outline
    halo = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    ImageDraw.Draw(halo).polygon([apex, bl, br], outline=(139, 92, 246, 220),
                                 width=int(46 * w))
    layer.alpha_composite(halo.filter(ImageFilter.GaussianBlur(S * 0.014)))
    d = ImageDraw.Draw(layer)
    d.polygon([apex, bl, br], outline=(167, 139, 250, 255), width=int(20 * w))
    d.line([apex, bl], fill=(196, 181, 253, 255), width=int(9 * w))   # lit edge
    d.line([apex, mid], fill=(167, 139, 250, 90), width=int(7 * w))   # facet
    # sparkle where the beam lands (own layer: ImageDraw does not blend alpha)
    spark = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    sd = ImageDraw.Draw(spark)
    r = 46 * w
    sd.ellipse([entry[0]-r, entry[1]-r, entry[0]+r, entry[1]+r],
               fill=(255, 200, 120, 170))
    layer.alpha_composite(spark.filter(ImageFilter.GaussianBlur(S * 0.012)))
    d = ImageDraw.Draw(layer)
    r = 13 * w
    d.ellipse([entry[0]-r, entry[1]-r, entry[0]+r, entry[1]+r],
              fill=(255, 240, 214, 255))
    return layer


def save(img, path, size):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    img.resize((size, size), Image.LANCZOS).save(path, "PNG")
    print(path, size)


def main():
    full = background()
    full.alpha_composite(art(1.0))
    # adaptive foreground: keep the prism inside the ~66% safe zone
    fg = art(0.72)

    densities = {"mdpi": (48, 108), "hdpi": (72, 162), "xhdpi": (96, 216),
                 "xxhdpi": (144, 324), "xxxhdpi": (192, 432)}
    for name, (legacy, fore) in densities.items():
        save(full, os.path.join(ROOT, f"res/mipmap-{name}/ic_launcher.png"), legacy)
        save(fg, os.path.join(ROOT, f"res/mipmap-{name}/ic_launcher_foreground.png"), fore)
    save(full, os.path.join(ROOT, "icon-512.png"), 512)


if __name__ == "__main__":
    main()
