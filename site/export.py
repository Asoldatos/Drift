"""Shrinks unpacked scenes for the website.

  ./gradlew :tools:run --args="web <raw dir> debug-out/dog.scene ..."
  python3 site/export.py <raw dir>

Each scene becomes one picture per layer plus a small file with the depth grids.
"""
import json, os, sys
import numpy as np
from PIL import Image

RAW, OUT = sys.argv[1], os.path.join(os.path.dirname(os.path.abspath(__file__)), "scenes")
# name in debug-out: (name on the site, height of the canvas in pixels)
SCENES = {"dog2": ("beach", 1529), "dog": ("pug", 1500), "cat": ("cat", 1300), "landscape": ("valley", 1300), "street": ("city", 1300)}

def shrink(a, w, h):
    """a is premultiplied, so edges stay clean when resized."""
    return np.stack([np.asarray(Image.fromarray(a[..., c].astype(np.float32)).resize((w, h), Image.LANCZOS)) for c in range(4)], -1).clip(0, 255)

def spread(rgb, alpha):
    """Carries colour into the see-through part, so compression does not smear dark into the edge."""
    out = rgb * (alpha > 0); weight = (alpha > 0).astype(np.float32)
    for r in (2, 4, 8, 16, 32):
        h, w = weight.shape[:2]; small = (max(1, w // r), max(1, h // r))
        blur = lambda q: np.asarray(Image.fromarray(q).resize(small, Image.BOX).resize((w, h), Image.BILINEAR))
        n = blur(weight[..., 0]); c = np.stack([blur((out[..., i] * weight[..., 0]).astype(np.float32)) for i in range(3)], -1)
        hole = (weight[..., 0] == 0) & (n > .02)
        out[hole] = (c / np.maximum(n, 1e-6)[..., None])[hole]; weight[hole] = 1
    return out.clip(0, 255)

meta = {}
for src, (name, height) in SCENES.items():
    s = json.load(open(f"{RAW}/{src}/scene.json")); k = height / s["h"]; layers = []; grids = []
    for i, l in enumerate(s["layers"]):
        a = np.fromfile(f"{RAW}/{src}/{i}.rgba", np.uint8).reshape(l["h"], l["w"], 4)
        w, h = round(l["w"] * k), round(l["h"] * k); a = shrink(a, w, h) if k != 1 else a.astype(np.float32)
        al = a[..., 3:]; rgb = spread(np.where(al > 0, a[..., :3] * 255 / np.maximum(al, 1), 0), al)
        solid = i == 0
        im = Image.fromarray((rgb if solid else np.concatenate([rgb, al], -1)).round().astype(np.uint8), "RGB" if solid else "RGBA")
        im.save(f"{OUT}/{name}-{i}.webp", quality=84, method=6, alpha_quality=95, exact=True)
        g = l["depth"]; grids.append(np.array(g["v"], "<u2")); layers.append({"x": l["x"], "y": l["y"], "w": l["w"], "h": l["h"], "gw": g["w"], "gh": g["h"]})
    np.concatenate(grids).tofile(f"{OUT}/{name}.depth")
    meta[name] = {"w": s["w"], "h": s["h"], "pad": s["pad"], "focus": round(s["focus"], 4), "maxShift": round(s["maxShift"], 4), "average": s["average"], "layers": layers}
open(f"{OUT}/scenes.js", "w").write("export default " + json.dumps(meta, separators=(",", ":")) + "\n")
