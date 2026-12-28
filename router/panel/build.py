#!/usr/bin/env python3
import gzip
import hashlib
import json
import math
import re
import shutil
from pathlib import Path

from PIL import Image

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
OUT = HERE / "build"
UI = ROOT / "ui"
ICONS = HERE / "remix.json"
LOGO = HERE
FLAGS = ROOT.parent / "desktop" / "assets" / "flags"
COUNTRIES = """ae al am ar at au az ba be bg br by ca ch cl cn co cy cz de dk ee eg es fi fr gb ge gr hk hr hu id ie il in iq ir is it jo jp
ke kg kh kr kz lk lt lu lv ma md me mk mn mt mx my ng nl no np nz pa pe ph pk pl pt py qa ro rs ru sa se sg si sk th tj tm tn tr tw ua us uy uz vn za"""
COLS, CELL = 12, (104, 78)
JSYAML = HERE / "vendor" / "js-yaml.min.js"
SITE_FONTS = HERE / "vendor"


def svg(name):
    t = (LOGO / name).read_text()
    t = re.sub(r"#1e1a1d", "currentColor", t[t.index("<svg"):])
    t = re.sub(r'\s(width|height)="[^"]*"', "", t, count=2)
    return re.sub(r"\s+", " ", t)


def mark():
    d = re.search(r'\sd="([^"]+)"', (LOGO / "mark.svg").read_text()).group(1)
    return f'<svg viewBox="304 305 420 420" fill="currentColor"><path d="{re.sub(chr(10), " ", d).strip()}"/></svg>'


def sprite():
    codes = [c for c in COUNTRIES.split() if (FLAGS / f"{c}.png").is_file()]
    rows = -(-len(codes) // COLS)
    im = Image.new("RGB", (COLS * CELL[0], rows * CELL[1]))
    for i, c in enumerate(codes):
        im.paste(Image.open(FLAGS / f"{c}.png").convert("RGBA").convert("RGB").resize(CELL, Image.LANCZOS), (i % COLS * CELL[0], i // COLS * CELL[1]))
    im.save(OUT / "flags.webp", quality=58, method=6)
    return codes, rows


def rounded(points):
    out, n = [], len(points)
    for i in range(n):
        (ax, ay, _), (x, y, r), (bx, by, _) = points[i - 1], points[i], points[(i + 1) % n]
        ua, ub = math.hypot(ax - x, ay - y), math.hypot(bx - x, by - y)
        a, b = ((ax - x) / ua, (ay - y) / ua), ((bx - x) / ub, (by - y) / ub)
        half = math.acos(max(-1, min(1, a[0] * b[0] + a[1] * b[1]))) / 2
        cut = min(r / math.tan(half), ua / 2, ub / 2)
        r = cut * math.tan(half)
        if r < 1e-6:
            out.append((x, y))
            continue
        k = math.hypot(a[0] + b[0], a[1] + b[1])
        d = r / math.sin(half)
        cx, cy = x + (a[0] + b[0]) / k * d, y + (a[1] + b[1]) / k * d
        s, e = math.atan2(y + a[1] * cut - cy, x + a[0] * cut - cx), math.atan2(y + b[1] * cut - cy, x + b[0] * cut - cx)
        turn = (e - s + math.pi) % (2 * math.pi) - math.pi
        out += [(cx + r * math.cos(s + turn * t / 12), cy + r * math.sin(s + turn * t / 12)) for t in range(13)]
    return out


def around(corners, reps):
    out = []
    for i in range(reps):
        a = 2 * math.pi * i / reps
        out += [((x - .5) * math.cos(a) - (y - .5) * math.sin(a), (x - .5) * math.sin(a) + (y - .5) * math.cos(a), r) for x, y, r in corners]
    return out


def star(n, inner, r):
    return [((1 if i % 2 == 0 else inner) * math.cos(math.pi * i / n - math.pi / 2), (1 if i % 2 == 0 else inner) * math.sin(math.pi * i / n - math.pi / 2), r) for i in range(2 * n)]


def polar(outline, turn=0.0, n=72):
    pts = [(x * math.cos(turn) - y * math.sin(turn), x * math.sin(turn) + y * math.cos(turn)) for x, y in outline]
    far, res = max(math.hypot(*p) for p in pts), []
    for i in range(n):
        a = 2 * math.pi * i / n
        c, s, best = math.cos(a), math.sin(a), 0
        for (x1, y1), (x2, y2) in zip(pts, pts[1:] + pts[:1]):
            p, q = x1 * s - y1 * c, x2 * s - y2 * c
            if p * q <= 0 and p != q:
                t = p / (p - q)
                best = max(best, (x1 + (x2 - x1) * t) * c + (y1 + (y2 - y1) * t) * s)
        res.append((best / far * c, best / far * s))
    return res


def path(pts):
    k = lambda v: round(v * 100)
    mids = [((a[0] + b[0]) / 2, (a[1] + b[1]) / 2) for a, b in zip(pts[-1:] + pts[:-1], pts)]
    x, y = k(mids[0][0]), k(mids[0][1])
    d = f"M{x} {y}"
    for p, m in zip(pts, mids[1:] + mids[:1]):
        d += f"q{k(p[0]) - x} {k(p[1]) - y} {k(m[0]) - x} {k(m[1]) - y}"
        x, y = k(m[0]), k(m[1])
    return re.sub(r" -", "-", d) + "z"


def loader():
    circle = [(math.cos(2 * math.pi * i / 90), math.sin(2 * math.pi * i / 90)) for i in range(90)]
    pill = [(x + (.5 if x > 0 else -.5), y) for x, y in circle]
    shapes = [
        polar(rounded(around([(.193, .277, .053), (.176, .055, .053)], 10))),
        polar(rounded(star(9, .8, .5))),
        polar(rounded(around([(.5, -.009, .172)], 5))),
        polar(pill, -math.pi / 4),
        polar(rounded(star(8, .8, .15))),
        polar(rounded(around([(1.237, 1.236, .258), (.5, .918, .233)], 4))),
        polar([(x, y * .64) for x, y in circle], -math.pi / 4),
    ]
    return [path(s) for s in shapes]


def main():
    src = (HERE / "app.html").read_text()
    icons = json.loads(ICONS.read_text()) | json.loads((HERE / "services.json").read_text())
    script = src[src.index("<script>"):]
    used = {w for w in re.findall(r"""['"]([a-z_]+)['"]""", script) if w in icons}
    used |= {f"{w}_on" for w in used if f"{w}_on" in icons}
    missing = sorted(set(re.findall(r"\bic\('(\w+)'", script)) - set(icons))
    assert not missing, f"no such icons: {missing}"
    symbols = "".join(f'<symbol id="i-{n}" viewBox="0 0 24 24"><path d="{icons[n]}"/></symbol>' for n in sorted(used))
    yaml_js = JSYAML.read_text()
    OUT.mkdir(exist_ok=True)
    flags, rows = sprite()
    html = src
    for key, val in {"SPRITE": f'<svg hidden>{symbols}</svg>', "LOCKUP": json.dumps(svg("lockup.svg")), "MARKSVG": json.dumps(mark()),
                     "SHAPES": json.dumps(loader(), separators=(",", ":")),
                     "FLAGLIST": json.dumps(" ".join(flags)), "FLAGCOLS": str(COLS), "FLAGROWS": str(rows)}.items():
        assert key in html, key
        html = html.replace(key, val)
    fonts = {"rf-cyr.woff2": SITE_FONTS / "roboto-flex-cyrillic.woff2", "rf-lat.woff2": SITE_FONTS / "roboto-flex-latin.woff2"}
    UI.mkdir(exist_ok=True)
    for name, file in fonts.items():
        shutil.copyfile(file, OUT / name)
    (OUT / "yaml.js").write_text(yaml_js)
    assets = [*fonts, "flags.webp", "yaml.js"]
    build = hashlib.sha256(b"".join([html.encode(), *((OUT / n).read_bytes() for n in assets)])).hexdigest()[:12]
    for name in assets:
        assert name in html, name
        html = html.replace(name, f"{name}?{build}")
    (OUT / "index.html").write_text(html)
    gz = lambda data: gzip.compress(data, compresslevel=9, mtime=0)
    (UI / "index.html.gz").write_bytes(gz(html.encode()))
    (UI / "yaml.js.gz").write_bytes(gz(yaml_js.encode()))
    (UI / "build").write_text(build + "\n")
    for name in (*fonts, "flags.webp"):
        shutil.copyfile(OUT / name, UI / name)
    total = sum(p.stat().st_size for p in UI.iterdir())
    print(f"icons {len(used)}, index {len(html)} B, packed {(UI / 'index.html.gz').stat().st_size} B, embedded {total} B")


if __name__ == "__main__":
    main()
