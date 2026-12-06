from pathlib import Path
from PIL import Image, ImageDraw

SRC = Path("design/icon_source.png")
RES = Path("app/src/main/res")
BG_HEX = (7, 6, 12, 255)  # #07060C

LEGACY_SIZES = {
    "mipmap-mdpi": 48,
    "mipmap-hdpi": 72,
    "mipmap-xhdpi": 96,
    "mipmap-xxhdpi": 144,
    "mipmap-xxxhdpi": 192,
}

ADAPTIVE_SIZES = {
    "mipmap-mdpi": 108,
    "mipmap-hdpi": 162,
    "mipmap-xhdpi": 216,
    "mipmap-xxhdpi": 324,
    "mipmap-xxxhdpi": 432,
}

def trim_dark_border(img: Image.Image) -> Image.Image:
    rgba = img.convert("RGBA")
    px = rgba.load()
    w, h = rgba.size
    min_x, min_y, max_x, max_y = w, h, 0, 0
    for y in range(h):
        for x in range(w):
            r, g, b, a = px[x, y]
            if a > 12 and (r > 18 or g > 18 or b > 18):
                if x < min_x: min_x = x
                if y < min_y: min_y = y
                if x > max_x: max_x = x
                if y > max_y: max_y = y
    if max_x <= min_x or max_y <= min_y:
        return rgba
    bw, bh = max_x - min_x + 1, max_y - min_y + 1
    side = max(bw, bh)
    cx, cy = (min_x + max_x) // 2, (min_y + max_y) // 2
    x0 = max(0, cx - side // 2)
    y0 = max(0, cy - side // 2)
    x1 = min(w, x0 + side)
    y1 = min(h, y0 + side)
    cropped = rgba.crop((x0, y0, x1, y1))
    square = Image.new("RGBA", (side, side), (0, 0, 0, 0))
    square.paste(cropped, ((side - cropped.width) // 2, (side - cropped.height) // 2))
    return square

def main():
    assert SRC.exists(), f"Missing icon source: {SRC}"
    art = trim_dark_border(Image.open(SRC))

    for folder, size in ADAPTIVE_SIZES.items():
        out_dir = RES / folder
        out_dir.mkdir(parents=True, exist_ok=True)
        # Keep artwork inside Android's 66% safe zone so edges never clip
        fg = Image.new("RGBA", (size, size), (0, 0, 0, 0))
        inner = int(size * 0.66)
        resized = art.resize((inner, inner), Image.Resampling.LANCZOS)
        off = (size - inner) // 2
        fg.paste(resized, (off, off), resized)
        fg.save(out_dir / "ic_launcher_foreground.png", optimize=True)

    for folder, size in LEGACY_SIZES.items():
        out_dir = RES / folder
        out_dir.mkdir(parents=True, exist_ok=True)
        canvas = Image.new("RGBA", (size, size), BG_HEX)
        inner = int(size * 0.88)
        resized = art.resize((inner, inner), Image.Resampling.LANCZOS)
        off = (size - inner) // 2
        canvas.paste(resized, (off, off), resized)
        canvas.save(out_dir / "ic_launcher.png", optimize=True)

        mask = Image.new("L", (size, size), 0)
        ImageDraw.Draw(mask).ellipse((0, 0, size - 1, size - 1), fill=255)
        round_icon = Image.new("RGBA", (size, size), (0, 0, 0, 0))
        round_icon.paste(canvas, (0, 0), mask)
        round_icon.save(out_dir / "ic_launcher_round.png", optimize=True)

    print("Generated all Adaptive & Legacy icons cleanly.")

if __name__ == "__main__":
    main()
