#!/usr/bin/env python3
"""Applies the Pulsgram changes to a clean Telegram-iOS checkout (UPSTREAM_COMMIT).
Usage: python3 scripts/apply.py path/to/tg
Every edit asserts that its anchor exists exactly once, so an upstream change fails loudly here, not in the build."""
import json, pathlib, re, shutil, sys

KIT = pathlib.Path(__file__).resolve().parent.parent
TG = pathlib.Path(sys.argv[1]).resolve()
APP = TG / "Telegram/Telegram-iOS"

ICONS = [  # (alternate icon name, label in the icon picker)
    ("PulsDefault", "Пульсграм"),
    ("PulsNothing", "Nothing"),
    ("PulsNothingLight", "Nothing светлый"),
    ("PulsRed", "Красный"),
    ("PulsGraphite", "Графит"),
    ("PulsSunset", "Закат"),
]
# primary icon gradient (#2F6BFF -> #5B3DF5)
GRADIENT = ["srgb:0.18431,0.41961,1.00000,1.00000", "srgb:0.35686,0.23922,0.96078,1.00000"]


def edit(path, old, new, count=1):
    p = TG / path
    s = p.read_text()
    n = s.count(old)
    assert n == count, f"{path}: expected {count} of {old[:60]!r}, found {n}"
    p.write_text(s.replace(old, new))


# 1. Name under the icon
edit("Telegram/BUILD", "<key>CFBundleDisplayName</key>\n    <string>Telegram</string>",
     "<key>CFBundleDisplayName</key>\n    <string>Пульсграм</string>", count=2)  # app + AppNameInfoPlist (extensions)

# 2. Primary icon (Icon Composer): our layers, our gradient
for f in ("Plane.svg", "Oval.svg"):
    shutil.copy(KIT / "resources/ios/Telegram.icon/Assets" / f, APP / "Telegram.icon/Assets" / f)
icon_json = APP / "Telegram.icon/icon.json"
ij = json.loads(icon_json.read_text())
oval = [l for g in ij["groups"] for l in g["layers"] if l.get("name") == "Oval"]
assert len(oval) == 1, "Oval layer not found in Telegram.icon"
oval[0]["fill-specializations"] = [
    {"value": {"linear-gradient": GRADIENT}},
    {"appearance": "dark", "value": {"linear-gradient": GRADIENT}},
]
icon_json.write_text(json.dumps(ij, indent=2) + "\n")

# 3. Alternate icons: ours instead of Telegram's (incl. premium ones)
for name, _ in ICONS:
    dst = APP / f"{name}.alticon"
    shutil.rmtree(dst, ignore_errors=True)
    shutil.copytree(KIT / f"resources/ios/{name}.alticon", dst)
p = TG / "Telegram/BUILD"
s = p.read_text()
s, n = re.subn(r"alternate_icon_folders = \[[^\]]*\]",
               "alternate_icon_folders = [\n" + "".join(f'    "{n}",\n' for n, _ in ICONS) + "]", s)
assert n == 1, "alternate_icon_folders not found"
p.write_text(s)


def icon_dict(name):
    files = "".join(f"            <string>{name}_{x}x{x}</string>\n"
                    for x in (20, 29, 40, 58, 60, 76, 80, 87, 120, 152, 167, 180))
    return (f"    <key>{name}</key>\n    <dict>\n        <key>CFBundleIconFiles</key>\n        <array>\n{files}"
            "        </array>\n        <key>UIPrerenderedIcon</key>\n        <true/>\n    </dict>\n")


for plist in ("AlternateIcons.plist", "AlternateIcons-iPad.plist"):
    p = APP / plist
    s = p.read_text()
    a, b = s.index("<dict>"), s.rindex("</dict>")
    p.write_text(s[:a] + "<dict>\n" + "".join(icon_dict(n) for n, _ in ICONS) + s[b:])

# icon list offered in Settings -> Appearance
p = TG / "submodules/TelegramUI/Sources/AppDelegate.swift"
s = p.read_text()
start = s.index('var icons = [\n                    PresentationAppIcon(name: "BlueIcon"')
end = s.index("return icons", start)
s = (s[:start] + "let icons = [\n" + ",\n".join(
    f'                    PresentationAppIcon(name: "{n}", imageName: "{n}"' + (", isDefault: true" if i == 0 else "") + ")"
    for i, (n, _) in enumerate(ICONS)) + "\n                ]\n                " + s[end:])
p.write_text(s)

# labels under the icons
edit("submodules/SettingsUI/Sources/Themes/ThemeSettingsAppIconItem.swift",
     '                            switch icon.name {\n',
     '                            switch icon.name {\n' + "".join(
         f'                                case "{n}":\n                                    name = "{label}"\n'
         for n, label in ICONS))

print("Pulsgram applied to", TG)
