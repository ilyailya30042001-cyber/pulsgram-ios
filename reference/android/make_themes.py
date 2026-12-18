#!/usr/bin/env python3
"""Generates the Nothing-style themes (overlay/.../assets/nothing_{light,dark}.attheme).

Usage: python3 dev/make_themes.py /path/to/Telegram   (a clean checkout at UPSTREAM_COMMIT)

Takes the full colour set (ThemeColors defaults + day.attheme / night.attheme) and turns it
into a monochrome palette with one red accent:
  * blue/cyan accents        -> Nothing red
  * tinted greys and pastels -> neutral grey of the same lightness
  * other hues (green online dots, red errors, avatar colours) stay as they are
  * dark theme: backgrounds pushed to true black (OLED), as Nothing OS does
then applies a few hand-picked overrides (bubbles, backgrounds).
"""
import colorsys
import io
import pathlib
import re
import sys

RED_LIGHT = 0xFFD71921
RED_DARK = 0xFFEB2B32

OVERRIDES = {
    "light": {
        "windowBackgroundWhite": 0xFFFFFFFF,
        "windowBackgroundGray": 0xFFF2F2F2,
        "actionBarDefault": 0xFFFFFFFF,
        "actionBarDefaultTitle": 0xFF000000,
        "actionBarDefaultIcon": 0xFF000000,
        "chats_menuBackground": 0xFFFFFFFF,
        "chat_wallpaper": None,  # the embedded dot-grid wallpaper is used instead
        "chat_inBubble": 0xFFFFFFFF,
        "chat_inBubbleSelected": 0xFFE6E6E6,
        "chat_outBubble": 0xFF141414,
        "chat_outBubbleSelected": 0xFF2B2B2B,
        "chat_outBubbleGradient": 0,
        "chat_outBubbleGradient2": 0,
        "chat_outBubbleGradient3": 0,
        "chat_messagePanelBackground": 0xFFFFFFFF,
        "chats_actionBackground": 0xFF000000,
        "chats_actionPressedBackground": 0xFF333333,
        "chats_actionIcon": 0xFFFFFFFF,
    },
    "dark": {
        "windowBackgroundWhite": 0xFF000000,
        "windowBackgroundGray": 0xFF0D0D0D,
        "actionBarDefault": 0xFF000000,
        "actionBarDefaultTitle": 0xFFFFFFFF,
        "actionBarDefaultIcon": 0xFFFFFFFF,
        "chats_menuBackground": 0xFF000000,
        "chat_wallpaper": None,
        "chat_inBubble": 0xFF1A1A1A,
        "chat_inBubbleSelected": 0xFF2A2A2A,
        "chat_outBubble": 0xFF2E2E2E,
        "chat_outBubbleSelected": 0xFF3D3D3D,
        "chat_outBubbleGradient": 0,
        "chat_outBubbleGradient2": 0,
        "chat_outBubbleGradient3": 0,
        "chat_messagePanelBackground": 0xFF000000,
        "chats_actionBackground": 0xFFFFFFFF,
        "chats_actionPressedBackground": 0xFFCCCCCC,
        "chats_actionIcon": 0xFF000000,
        "chat_outLoader": RED_DARK,  # play/download circle in own messages; icon stays white
        "chat_outLoaderSelected": RED_DARK,
        "glass_tabUnselected": RED_DARK,  # bottom tab bar labels/icons; the converted default is near-black
    },
}

KEEP_PREFIXES = ("avatar_", "chat_attach", "calls_", "voipgroup_", "key_chat_status", "statisticChartLine_",
                 "location_", "chat_serviceBackground", "premium", "code_", "chats_attachMessage")


# secondary text inside message bubbles stays grey; only lines, progress and selection get the accent
SECONDARY_TEXT = re.compile(r"^chat_(in|out)\w*(Time|Views|SentClock|Menu|InfoText|Duration|Perfomer|Phone|MediaMessage)")


def defaults(tg):
    src = (tg / "TMessagesProj/src/main/java/org/telegram/ui/ActionBar/ThemeColors.java").read_text()
    consts = {m[0]: int(m[1], 16) for m in re.findall(r"static final int (\w+) = 0x([0-9a-fA-F]{8});", src)}
    names = dict(re.findall(r"colorKeysMap\.put\((key_\w+), \"(\w+)\"\);", src))
    out = {}
    for key, val in re.findall(r"defaultColors\[(key_\w+)\] = ([^;]+);", src):
        val = val.strip()
        if key not in names:
            continue
        m = re.fullmatch(r"0x([0-9a-fA-F]{1,8})", val)
        if m:
            out[names[key]] = int(m[1], 16)
        elif val in consts:
            out[names[key]] = consts[val]
        elif re.fullmatch(r"-?\d+", val):
            out[names[key]] = int(val) & 0xFFFFFFFF
    return out


def read_theme(path):
    out = {}
    for line in path.read_text().splitlines():
        if "=" not in line or line.startswith("WPS"):
            continue
        k, v = line.split("=", 1)
        v = v.strip()
        out[k.strip()] = (int(v[1:], 16) if v.startswith("#") else int(v)) & 0xFFFFFFFF
    return out


def convert(key, c, dark):
    if key in ("wallpaperFileOffset",) or key.startswith(KEEP_PREFIXES):
        return c
    a, r, g, b = c >> 24 & 255, c >> 16 & 255, c >> 8 & 255, c & 255
    h, l, s = colorsys.rgb_to_hls(r / 255, g / 255, b / 255)
    hue = h * 360
    accent = RED_DARK if dark else RED_LIGHT
    secondary = SECONDARY_TEXT.search(key) is not None
    if s > 0.25 and 185 <= hue <= 265 and 0.2 < l < 0.82 and not secondary:
        return (a << 24) | (accent & 0xFFFFFF)
    if s > 0.25 and not (185 <= hue <= 265):
        return c  # semantic colours: green, red, orange, purple...
    # tinted grey / pastel / very dark blue -> neutral grey with the same lightness
    if dark and l < 0.16:
        l = l * 0.35  # true black backgrounds
    v = round(l * 255)
    return (a << 24) | (v << 16) | (v << 8) | v


# Nothing-style dot grid, embedded into the theme file after a "WPS" line (Telegram's theme format)
WALLPAPER = {
    "light": ((0xF2, 0xF2, 0xF2), (0xD2, 0xD2, 0xD2)),
    "dark": ((0x00, 0x00, 0x00), (0x2A, 0x2A, 0x2A)),
}


def wallpaper_png(dark, width=1440, height=3200, step=48, radius=4.0, ss=4):
    from PIL import Image, ImageDraw
    bg, dot = WALLPAPER["dark" if dark else "light"]
    # draw one supersampled tile, downscale it (anti-aliased dots), then tile it over the whole picture
    tile = Image.new("RGB", (step * ss, step * ss), bg)
    c = step * ss / 2
    r = radius * ss
    ImageDraw.Draw(tile).ellipse([c - r, c - r, c + r, c + r], fill=dot)
    tile = tile.resize((step, step), Image.LANCZOS)
    img = Image.new("RGB", (width, height), bg)
    ox = (width % step) // 2
    oy = (height % step) // 2
    for y in range(oy - step, height, step):
        for x in range(ox - step, width, step):
            img.paste(tile, (x, y))
    out = io.BytesIO()
    img.save(out, "PNG", optimize=True)
    return out.getvalue()


def build(tg, base, dark):
    colors = defaults(tg)
    colors.update(read_theme(tg / "TMessagesProj/src/main/assets" / base))
    out = {k: convert(k, v, dark) for k, v in colors.items()}
    for k, v in OVERRIDES["dark" if dark else "light"].items():
        if v is None:
            out.pop(k, None)
        else:
            out[k] = v
    lines = []
    for k in sorted(out):
        v = out[k]
        lines.append(f"{k}={v - (1 << 32) if v >= 1 << 31 else v}")
    return ("\n".join(lines) + "\n").encode() + b"WPS\n" + wallpaper_png(dark) + b"\nWPE\n"


def main():
    tg = pathlib.Path(sys.argv[1])
    kit = pathlib.Path(__file__).resolve().parent.parent
    dst = kit / "overlay/TMessagesProj/src/main/assets"
    dst.mkdir(parents=True, exist_ok=True)
    (dst / "nothing_light.attheme").write_bytes(build(tg, "day.attheme", False))
    (dst / "nothing_dark.attheme").write_bytes(build(tg, "night.attheme", True))
    print("written to", dst)


if __name__ == "__main__":
    main()
