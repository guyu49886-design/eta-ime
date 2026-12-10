#!/usr/bin/env python3
# 无第三方依赖：手写 PNG 编码器 + 解析式光栅化，复现 adaptive-icon 两个 vector。
import math, struct, zlib

OUT = "/workspace/eta-ime/docs/icon-preview.png"
PAPER = (243, 244, 248)

# ---------- PNG 写入 ----------
def write_png(path, w, h, rows):
    raw = b"".join(b"\x00" + bytes(r) for r in rows)
    def chunk(t, d):
        c = struct.pack(">I", len(d)) + t + d
        return c + struct.pack(">I", zlib.crc32(t + d) & 0xFFFFFFFF)
    png = (b"\x89PNG\r\n\x1a\n"
           + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0))
           + chunk(b"IDAT", zlib.compress(raw, 9))
           + chunk(b"IEND", b""))
    open(path, "wb").write(png)

# ---------- 形状 ----------
def rr_cov(x, y, x1, y1, x2, y2, r):
    dx = max(x1 + r - x, 0.0, x - (x2 - r))
    dy = max(y1 + r - y, 0.0, y - (y2 - r))
    if dx == 0.0 and dy == 0.0:
        return 1.0
    d = math.hypot(dx, dy)
    return 1.0 if d <= r else 0.0

SHAPES = [  # x1,y1,x2,y2,r,alpha
    (29, 31, 40, 77, 5.5, 1.00),   # 竖笔
    (29, 31, 73, 43, 6.0, 1.00),   # 上横
    (29, 48, 62, 59, 5.5, 0.88),   # 中横
    (29, 65, 73, 77, 6.0, 1.00),   # 下横
]

def bez_y(t):
    mt = 1 - t
    return mt**3 * 74 + 3 * mt * mt * t * 42 + 3 * mt * t * t * 100 + t**3 * 58

def bez_x(t):
    mt = 1 - t
    return mt**3 * -24 + 3 * mt * mt * t * 16 + 3 * mt * t * t * 62 + t**3 * 132

def wave_y(x):
    if x <= -24 or x >= 132:
        return 1e9
    lo, hi = 0.0, 1.0
    for _ in range(28):
        mid = (lo + hi) / 2
        if bez_x(mid) < x:
            lo = mid
        else:
            hi = mid
    return bez_y((lo + hi) / 2)

def pixel(x, y, mask):
    # 底板渐变 8,4 -> 108,96
    t = ((x - 8) * 100 + (y - 4) * 92) / (100.0 * 100 + 92.0 * 92)
    t = 0.0 if t < 0 else (1.0 if t > 1 else t)
    r = 0x0E + (0x2F - 0x0E) * t
    g = 0x17 + (0x6B - 0x17) * t
    b = 0x40 + (0xFF - 0x40) * t
    # 10% 白弧
    if y > wave_y(x):
        r, g, b = r + (255 - r) * .10, g + (255 - g) * .10, b + (255 - b) * .10
    # 前景
    a = 0.0
    for x1, y1, x2, y2, rad, al in SHAPES:
        if rr_cov(x, y, x1, y1, x2, y2, rad):
            a = max(a, al)
    dcx, dcy, dr = 74.5, 52.0, 4.3
    dd = math.hypot(x - dcx, y - dcy)
    if dd <= dr:
        a = max(a, 0.82 * (1.0 if dr - dd > 0.3 else (dr - dd) / 0.3))
    if a:
        r, g, b = r + (255 - r) * a, g + (255 - g) * a, b + (255 - b) * a
    if not mask(x, y):
        r = r + (PAPER[0] - r) * 0.94
        g = g + (PAPER[1] - g) * 0.94
        b = b + (PAPER[2] - b) * 0.94
    return (int(r), int(g), int(b))

def tile(size, tile_px, mask):
    rows = []
    ss = 2
    for py in range(size):
        row = []
        for px in range(size):
            ar = ag = ab = 0
            for sy in range(ss):
                for sx in range(ss):
                    x = (px + (sx + .5) / ss) / size * 108.0
                    y = (py + (sy + .5) / ss) / size * 108.0
                    cr, cg, cb = pixel(x, y, mask)
                    ar += cr; ag += cg; ab += cb
            n = ss * ss
            row += [ar // n, ag // n, ab // n]
        rows.append(row)
    return rows

def circle_mask(x, y):
    return math.hypot(x - 54, y - 54) <= 36

def squircle_mask(zoom=1.0):
    h = 36.0 / zoom
    def f(x, y):
        return (abs((x - 54) / h) ** 4.2 + abs((y - 54) / h) ** 4.2) <= 1.0
    return f

SIZE = 288
GAP = 18
masks = [circle_mask, squircle_mask(1.0), squircle_mask(1.16)]
W = SIZE * 3 + GAP * 4
H = SIZE + GAP * 2
sheet = [[PAPER[0]] * 0 for _ in range(0)]  # placeholder

canvas = bytearray()
for _ in range(H):
    canvas += bytes(PAPER) * W

offset = GAP
for m in masks:
    t = tile(SIZE, SIZE, m)
    start = GAP
    for yy in range(SIZE):
        pos = ((start + yy) * W + offset) * 3
        canvas[pos:pos + SIZE * 3] = bytes(t[yy])
    offset += SIZE + GAP

rows = [canvas[i * W * 3:(i + 1) * W * 3] for i in range(H)]
write_png(OUT, W, H, rows)
print("ok", OUT, W, "x", H)
