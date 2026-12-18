#!/usr/bin/env python3
"""Renders resources/ios/ (alternate icon PNGs and the primary .icon layers) from resources/icons/*.svg.
Needs Playwright with Chromium (only used to rasterize SVG). Usage: python3 dev/make_ios_icons.py"""
import pathlib, re, subprocess, json, tempfile
KIT = pathlib.Path(__file__).resolve().parent.parent
SRC = KIT / "resources/icons"
OUT = KIT / "resources/ios"
# alternate icon name -> source svg; the same file names as upstream's New1.alticon
ICONS = {"PulsDefault": "1-Pulsgram", "PulsNothing": "2-Nothing", "PulsNothingLight": "3-NothingLight",
         "PulsRed": "4-Red", "PulsGraphite": "5-Graphite", "PulsSunset": "6-Sunset"}
FILES = {"{n}-76.png": 76, "{n}-76@2x.png": 152, "{n}-83.5@2x.png": 167, "{n}@2x.png": 120, "{n}@3x.png": 180,
         "{n}_29x29.png": 29, "{n}_58x58.png": 58, "{n}_80x80.png": 80, "{n}_87x87.png": 87,
         "{n}_notification.png": 20, "{n}_notification@2x.png": 40, "{n}_notification@3x.png": 60}

jobs = []
for name, svg in ICONS.items():
    d = OUT / f"{name}.alticon"; d.mkdir(parents=True, exist_ok=True)
    for pat, px in FILES.items():
        jobs.append((str(SRC / f"{svg}.svg"), px, str(d / pat.format(n=name))))

# primary icon (Icon Composer): background square + bubble/pulse layer, from icon 1
s = (SRC / "1-Pulsgram.svg").read_text()
paths = re.findall(r'<path [^>]*/>', s)
layer = f'<svg xmlns="http://www.w3.org/2000/svg" width="1024" height="1024" viewBox="14 14 80 80">{"".join(paths[2:])}</svg>'
ic = OUT / "Telegram.icon/Assets"; ic.mkdir(parents=True, exist_ok=True)
(ic / "Plane.svg").write_text(layer)
(ic / "Oval.svg").write_text('<svg xmlns="http://www.w3.org/2000/svg" width="1024" height="1024" viewBox="0 0 1024 1024">'
                             '<rect width="1024" height="1024" fill="#000000"/></svg>')

js = """const { chromium } = require('playwright'); const fs = require('fs');
(async () => { const b = await chromium.launch(); const p = await b.newPage();
  for (const [svg, px, out] of JSON.parse(process.argv[2])) {
    await p.setViewportSize({ width: px, height: px });
    const s = fs.readFileSync(svg, 'utf8').replace('width="1024" height="1024"', `width="${px}" height="${px}"`);
    await p.setContent(`<html><body style="margin:0">${s}</body></html>`);
    await p.locator('svg').screenshot({ path: out });
  } await b.close(); })();"""
with tempfile.NamedTemporaryFile("w", suffix=".js", delete=False) as f:
    f.write(js)
subprocess.run(["node", f.name, json.dumps(jobs)], check=True)
from PIL import Image
for _, _, out in jobs:  # app icons must be opaque
    Image.open(out).convert("RGB").save(out, optimize=True)
print(len(jobs), "png written to", OUT)
