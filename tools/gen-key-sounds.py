#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""生成 Android 输入法按键音（WAV / PCM 16-bit / mono / 44100Hz）。

只依赖 Python 标准库（wave / math / struct），可重复执行、覆盖生成：
    python3 tools/gen-key-sounds.py

音色模型（每帧）：
    body      = sin(2*pi*f0*t) * exp(-t/tau)          低频主体，tau = 时长/3
    transient = 0.18 * sin(2*pi*2200*t) * exp(-t/0.4ms)  前 1.5ms 触点感
    gain      = 0.8ms 淡入 × 1ms 淡出（首尾采样严格为 0）
输出统一归一化到峰值 18294（-5.01 dBFS，不削波）。
"""

import math
import os
import struct
import wave

SR = 44100

PEAK_TARGET = 18294          # -5 dBFS 附近
FADE_IN_MS = 0.8
FADE_OUT_MS = 1.0
TRANSIENT_MS = 1.5
TRANSIENT_FREQ = 2200.0
TRANSIENT_AMP = 0.18         # 相对主体幅度
TRANSIENT_TAU_MS = 0.4       # 快速衰减

# (文件名, 采样数, 主体频率 Hz)
SPECS = [
    ("eta_click.wav", 265, 150.0),
    ("eta_delete.wav", 662, 120.0),
    ("eta_action.wav", 838, 105.0),
]

OUT_DIR = os.path.join(
    os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
    "app", "src", "main", "res", "raw",
)


def render(n, f0):
    """返回归一化到 PEAK_TARGET 的 int16 采样列表。"""
    dur = n / SR
    tau = dur / 3.0
    tau_tr = TRANSIENT_TAU_MS / 1000.0
    t_tr = TRANSIENT_MS / 1000.0
    fin = max(1, int(round(SR * FADE_IN_MS / 1000.0)))
    fout = max(1, int(round(SR * FADE_OUT_MS / 1000.0)))

    raw = []
    for i in range(n):
        t = i / SR
        body = math.sin(2.0 * math.pi * f0 * t) * math.exp(-t / tau)
        s = body
        if t < t_tr:
            s += (TRANSIENT_AMP
                  * math.sin(2.0 * math.pi * TRANSIENT_FREQ * t)
                  * math.exp(-t / tau_tr))

        # 增益包络：淡入按已过采样数，淡出按剩余采样数，末采样严格归零
        g = 1.0
        if i < fin:
            g *= i / fin
        remaining = n - 1 - i
        if remaining < fout:
            g *= remaining / fout

        raw.append(s * g)

    peak = max(abs(x) for x in raw) or 1.0
    scale = PEAK_TARGET / peak
    out = []
    for x in raw:
        v = int(round(x * scale))
        if v > 32767:
            v = 32767
        elif v < -32768:
            v = -32768
        out.append(v)
    return out


def write_wav(path, samples):
    with wave.open(path, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(SR)
        w.writeframes(struct.pack("<%dh" % len(samples), *samples))


def analyze(path):
    with wave.open(path, "rb") as w:
        nch = w.getnchannels()
        sw = w.getsampwidth()
        fr = w.getframerate()
        n = w.getnframes()
        data = w.readframes(n)
    samples = list(struct.unpack("<%dh" % n, data))

    peak = max(abs(v) for v in samples)
    rms = math.sqrt(sum(v * v for v in samples) / n) if n else 0.0
    cross = 0
    for a, b in zip(samples, samples[1:]):
        if (a >= 0) != (b >= 0):
            cross += 1
    zcr = cross / n if n else 0.0
    dur_ms = n / fr * 1000.0
    size = os.path.getsize(path)
    dbfs = 20.0 * math.log10(peak / 32768.0) if peak else float("-inf")
    clipped = sum(1 for v in samples if v in (32767, -32768))
    return {
        "path": os.path.abspath(path),
        "channels": nch,
        "sampwidth": sw,
        "rate": fr,
        "frames": n,
        "duration_ms": dur_ms,
        "peak": peak,
        "peak_dbfs": dbfs,
        "rms": rms,
        "zcr": zcr,
        "crossings": cross,
        "bytes": size,
        "clipped": clipped,
    }


def main():
    os.makedirs(OUT_DIR, exist_ok=True)
    rows = []
    for name, n, f0 in SPECS:
        path = os.path.join(OUT_DIR, name)
        write_wav(path, render(n, f0))
        rows.append((name, analyze(path)))

    hdr = ("file", "frames", "ms", "peak", "dBFS", "rms", "zcr", "bytes", "clip")
    print("{:<15}{:>8}{:>9}{:>8}{:>8}{:>9}{:>8}{:>9}{:>6}".format(*hdr))
    for name, r in rows:
        print("{:<15}{:>8}{:>9.3f}{:>8}{:>8.2f}{:>9.1f}{:>8.4f}{:>9}{:>6}".format(
            name, r["frames"], r["duration_ms"], r["peak"], r["peak_dbfs"],
            r["rms"], r["zcr"], r["bytes"], r["clipped"]))
    print()
    for name, r in rows:
        print("{}  {}Hz  {}bit  {}ch  {}B  {}".format(
            r["path"], r["rate"], r["sampwidth"] * 8, r["channels"],
            r["bytes"], "OK" if r["rate"] == SR and r["channels"] == 1
            and r["sampwidth"] == 2 and not r["clipped"] else "FAIL"))
        tol = PEAK_TARGET * 0.02
        if abs(r["peak"] - PEAK_TARGET) > tol:
            print("  WARN 峰值超出 ±2% 容差")


if __name__ == "__main__":
    main()