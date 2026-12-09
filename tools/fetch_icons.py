#!/usr/bin/env python3
"""从 google/material-design-icons 拉 Material Symbols SVG 并转 Android VectorDrawable。

来源：https://github.com/google/material-design-icons  (Apache-2.0)
素材目录：symbols/web/<name>/materialsymbolsoutlined/<name>_24px.svg
这些 SVG 的 viewBox 是 "0 -960 960 960"（基线在 y=0，字形向上为负），
所以生成的 VectorDrawable 用 viewport 960x960 并用 <group android:translateY="960">
把坐标搬进正区间，否则图形会画在可视区外（常见坑）。

用 curl 取文件：chroot 内 python urllib 会卡 DNS。
"""
import os
import re
import subprocess

ROOT = "/workspace/eta-ime"
OUT = os.path.join(ROOT, "app/src/main/res/drawable")
CACHE = os.path.join(ROOT, "tools/material-symbols")

ICONS = {
    "ic_backspace": "backspace",
    "ic_enter": "keyboard_return",
    "ic_shift": "keyboard_capslock",
    "ic_space": "space_bar",
    "ic_emoji": "mood",
    "ic_mic": "mic",
    "ic_translate": "translate",
    "ic_ai": "auto_awesome",
    "ic_paste": "content_paste",
    "ic_settings": "settings",
    "ic_language": "language",
    "ic_hide": "keyboard_hide",
    "ic_expand_less": "expand_less",
    "ic_expand_more": "expand_more",
    "ic_check": "check",
    "ic_close": "close",
    "ic_undo": "undo",
    "ic_copy": "content_copy",
    "ic_more": "more_horiz",
    "ic_arrow_up": "arrow_upward",
}
TM = ("https://cdn.jsdelivr.net/gh/google/material-design-icons@master/"
      "symbols/web/{n}/materialsymbolsoutlined/{n}_24px.svg")
TM2 = ("https://raw.githubusercontent.com/google/material-design-icons/master/"
       "symbols/web/{n}/materialsymbolsoutlined/{n}_24px.svg")

VB = re.compile(r'viewBox="(-?[\d.]+) (-?[\d.]+) (-?[\d.]+) (-?[\d.]+)"')


def fetch(url):
    p = subprocess.run(["curl", "-sL", "--max-time", "12", url],
                       capture_output=True)
    return p.stdout.decode("utf-8", "replace")


def convert(svg):
    vb = VB.search(svg)
    if vb:
        minx, miny, w, h = (float(v) for v in vb.groups())
    else:
        # 少数素材只有 width/height（坐标已经是 0..24）
        mw = re.search(r'\swidth="([\d.]+)"', svg)
        mh = re.search(r'\sheight="([\d.]+)"', svg)
        minx = miny = 0.0
        w = float(mw.group(1)) if mw else 24.0
        h = float(mh.group(1)) if mh else 24.0
    paths = re.findall(r'\sd="([^"]+)"', svg)
    paths = [p for p in paths if p.strip()]
    if not paths:
        raise ValueError("no path")
    body = "\n".join(
        '        <path\n'
        '            android:fillColor="#FFFFFFFF"\n'
        '            android:pathData="%s" />' % p for p in paths)
    # 负坐标平移进正区间
    tx, ty = (-minx if minx < 0 else 0), (-miny if miny < 0 else 0)
    group_attrs = ""
    if tx or ty:
        group_attrs = ('\n        android:translateX="%g"\n'
                       '        android:translateY="%g"' % (tx, ty))
    return ('<?xml version="1.0" encoding="utf-8"?>\n'
            '<!-- Material Symbols (Apache-2.0) https://github.com/google/material-design-icons -->\n'
            '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            '    android:width="24dp"\n'
            '    android:height="24dp"\n'
            '    android:viewportWidth="%g"\n'
            '    android:viewportHeight="%g">\n'
            '    <group%s>\n'
            '%s\n'
            '    </group>\n'
            '</vector>\n'
            % (w, h, group_attrs, body))


def main():
    os.makedirs(OUT, exist_ok=True)
    os.makedirs(CACHE, exist_ok=True)
    ok, fail = 0, []
    for res, name in sorted(ICONS.items()):
        svg = ""
        cached = os.path.join(CACHE, name + ".svg")
        if os.path.exists(cached) and os.path.getsize(cached) > 200:
            svg = open(cached, encoding="utf-8").read()
        else:
            for t in (TM, TM2):
                svg = fetch(t.format(n=name))
                if "<svg" in svg:
                    open(cached, "w", encoding="utf-8").write(svg)
                    break
        if "<svg" not in svg:
            fail.append(name + "(download)")
            continue
        try:
            xml = convert(svg)
        except ValueError as e:
            fail.append("%s(%s)" % (name, e))
            continue
        open(os.path.join(OUT, res + ".xml"), "w", encoding="utf-8").write(xml)
        ok += 1
    print("ok=%d fail=%s" % (ok, fail))


if __name__ == "__main__":
    main()