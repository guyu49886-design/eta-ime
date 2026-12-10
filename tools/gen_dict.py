#!/usr/bin/env python3
"""生成 assets/pinyin.txt 词库。

数据来源（均为开源）：
  * 词表 + 词频：https://github.com/fxsjy/jieba  (dict.txt, MIT)
  * 汉字读音：https://github.com/mozillazg/pinyin-data  (pinyin.txt, MIT)

输出格式（一行一个读音）：
    nihao 你好
    ni 你 尼 泥
高频词在前，同一读音下高频词在前，供 PinyinEngine 直接按顺序取候选。
"""
import os
import re
import subprocess
import sys
import unicodedata

ROOT = "/workspace/eta-ime"
OUT = os.path.join(ROOT, "app/src/main/assets/pinyin.txt")
OUT_INITIALS = os.path.join(ROOT, "app/src/main/assets/pinyin_initials.txt")
CACHE = os.path.join(ROOT, "tools/dict-cache")

JIEBA = "https://cdn.jsdelivr.net/gh/fxsjy/jieba@master/jieba/dict.txt"
JIEBA2 = "https://raw.githubusercontent.com/fxsjy/jieba/master/jieba/dict.txt"
PINYIN = "https://cdn.jsdelivr.net/gh/mozillazg/pinyin-data@master/pinyin.txt"
PINYIN2 = "https://raw.githubusercontent.com/mozillazg/pinyin-data/master/pinyin.txt"


def download(urls, dest):
    if os.path.exists(dest) and os.path.getsize(dest) > 10000:
        return dest
    os.makedirs(os.path.dirname(dest), exist_ok=True)
    for u in urls:
        p = subprocess.run(["curl", "-sL", "--max-time", "90", u],
                           capture_output=True)
        if len(p.stdout) > 10000:
            open(dest, "wb").write(p.stdout)
            return dest
    sys.exit("download failed: %s" % urls[0])


def toneless(syl):
    """带调拼音 -> 无调；ü -> v；保留一个 u 变体由调用方决定。"""
    s = unicodedata.normalize("NFD", syl)
    s = "".join(c for c in s if not unicodedata.combining(c))
    s = s.replace("ü", "v").replace("Ü", "V")
    s = re.sub(r"[^a-z]", "", s.lower())
    return s


def load_pinyin(path):
    table = {}
    pat = re.compile(r"^U\+([0-9A-Fa-f]+):\s*([^#]+)")
    for line in open(path, encoding="utf-8"):
        m = pat.match(line)
        if not m:
            continue
        ch = chr(int(m.group(1), 16))
        reads = [r.strip() for r in m.group(2).split(",") if r.strip()]
        table[ch] = [toneless(r) for r in reads if toneless(r)]
    return table


def main():
    jieba = download([JIEBA, JIEBA2], os.path.join(CACHE, "jieba-dict.txt"))
    py = download([PINYIN, PINYIN2], os.path.join(CACHE, "pinyin-data.txt"))
    table = load_pinyin(py)

    words = []  # (freq, word)
    for line in open(jieba, encoding="utf-8"):
        parts = line.split()
        if len(parts) < 2:
            continue
        w = parts[0]
        try:
            f = int(parts[1])
        except ValueError:
            continue
        if not (1 <= len(w) <= 5):
            continue
        if not all("\u4e00" <= c <= "\u9fa5" for c in w):
            continue
        words.append((f, w))
    words.sort(key=lambda x: -x[0])
    print("words total:", len(words))

    # 读音 -> 候选列表（按词频顺序）
    bucket = {}
    # 首字母 -> 候选词（简拼），只收 2~4 字词
    ibucket = {}
    iorder = []
    order = []
    taken = 0
    MAX_WORDS = 120000
    for f, w in words:
        seq = []
        ok = True
        for c in w:
            r = table.get(c)
            if not r:
                ok = False
                break
            seq.append(r[0])
        if not ok:
            continue
        key = "".join(seq)
        # 词里含 ü 时额外补一条 u 写法
        keys = [key]
        if "v" in key:
            keys.append(key.replace("v", "u"))
        # 简拼：每字取声母首字母，例如 nihao -> nh
        ini = "".join(x[:1] for x in seq if x)
        if 2 <= len(ini) <= 5 and len(w) >= 2:
            lst = ibucket.get(ini)
            if lst is None:
                lst = ibucket[ini] = []
                iorder.append(ini)
            if w not in lst and len(lst) < 24:
                lst.append(w)
        for k in keys:
            if not (1 <= len(k) <= 20):
                continue
            lst = bucket.get(k)
            if lst is None:
                lst = bucket[k] = []
                order.append(k)
            if w not in lst and len(lst) < 40:
                lst.append(w)
        taken += 1
        if taken >= MAX_WORDS:
            break
    print("keys:", len(order))

    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w", encoding="utf-8") as f:
        f.write("# EtaIME 拼音词库（自动生成，勿手改）\n")
        f.write("# 词表: jieba dict.txt (MIT) | 读音: pinyin-data (MIT)\n")
        f.write("# 格式: <无调拼音> <候选词，高频在前>\n")
        for k in order:
            f.write(k + " " + " ".join(bucket[k]) + "\n")
    print("wrote %s  %.1f KB" % (OUT, os.path.getsize(OUT) / 1024.0))

    with open(OUT_INITIALS, "w", encoding="utf-8") as f:
        f.write("# EtaIME 简拼索引（自动生成，勿手改）：首字母 -> 高频词\n")
        for k in iorder:
            f.write(k + " " + " ".join(ibucket[k]) + "\n")
    print("wrote %s  %.1f KB  keys=%d" % (
        OUT_INITIALS, os.path.getsize(OUT_INITIALS) / 1024.0, len(iorder)))


if __name__ == "__main__":
    main()