#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""从微信输入法 bwcn.bin 里抽取中文词表。

背景（完整逆向报告见 docs/wetype-dict.md）：
  bwcn.bin 不是裸 UTF-16 文本，也不是 UTF-8/GBK。它是一个自研容器：
    * 0x00-0x3FF      文件头（"0:" + u32=9）
    * 0x400-0xA00000  uint32 索引（单调递增，指向比特压缩区）
    * 0x540000-0x750000 比特压缩区 + 逗号分隔的拼音串池
    * 0xD30000-0x1B00000 **词条池**：以 0x50 0x01 为记录标记，紧跟 u8 字数，
                         汉字以 UTF-16LE 存放，但**每 2 个字插入 1 字节**（不是对齐填充，
                         是格式的一部分），所以直接按 2 字节步进解码会从第 3 个字起错位，
                         这就是"utf-16le 全量解码只有 26% 汉字、夹杂乱码"的原因。

本脚本用「常用字集合」做约束反解每条的字符偏移，实测命中率：
    L=2: (0,2)           99.9%
    L=3: (0,2,5)         99.9%
    L=4: (0,2,5,7)       99.9%
    L=5: (0,2,5,7,9)     99.8%
    L>=6 解不出（记录被拆成链式节点，本轮放弃，见报告）

频次：词条池里同词重复极少（37 万条里只有 1000 条重复），
所以频次优先取 jieba dict.txt 的真实词频；jieba 没有的词按长度给经验基值，
再整体归一化到 1..65535。
"""
import collections
import os
import re
import sys
import unicodedata

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
BWCN = "/data/local/tmp/eta/wt/assets/config/beta/bwcn.bin"
BASE_DICT = os.path.join(ROOT, "app/src/main/assets/pinyin.txt")
OUT = os.path.join(ROOT, "tools/data/wetype_words.txt")
JIEBA = os.path.join(ROOT, "tools/dict-cache/jieba-dict.txt")
PINYIN = os.path.join(ROOT, "tools/dict-cache/pinyin-data.txt")

MARK = b"\x50\x01"
# 实测得到的字符字节偏移（相对「长度字节之后」）
LAYOUT = {2: (0, 2), 3: (0, 2, 5), 4: (0, 2, 5, 7), 5: (0, 2, 5, 7, 9)}
# jieba 没有的词按字数给基值：2 字词最常用，5 字以上基本是专名
BASE_BY_LEN = {2: 900, 3: 520, 4: 300, 5: 160}
MAX_BYTES = 3 * 1024 * 1024


def toneless(s):
    s = unicodedata.normalize("NFD", s)
    s = "".join(c for c in s if not unicodedata.combining(c))
    return re.sub(r"[^a-z]", "", s.replace("ü", "v").lower())


def load_pinyin_table():
    tab = {}
    pat = re.compile(r"^U\+([0-9A-Fa-f]+):\s*([^#]+)")
    with open(PINYIN, encoding="utf-8") as f:
        for line in f:
            m = pat.match(line)
            if not m:
                continue
            ch = chr(int(m.group(1), 16))
            reads = []
            for r in m.group(2).split(","):
                t = toneless(r.strip())
                if t and re.fullmatch(r"[a-z]{1,6}", t):
                    reads.append(t)
            if reads:
                tab[ch] = reads
    return tab


def load_base():
    """现有词库：已知字集合 + 已知拼音键 + 词表。"""
    chars = collections.Counter()
    keys = set()
    words = {}
    with open(BASE_DICT, encoding="utf-8") as f:
        for raw in f:
            if raw.startswith("#"):
                continue
            p = raw.split()
            if len(p) < 2:
                continue
            keys.add(p[0])
            for w in p[1:]:
                words[w] = p[0]
                for c in w:
                    chars[c] += 1
    return chars, keys, words


def load_jieba():
    freq = {}
    with open(JIEBA, encoding="utf-8") as f:
        for line in f:
            p = line.split()
            if len(p) < 2:
                continue
            try:
                freq[p[0]] = int(p[1])
            except ValueError:
                pass
    return freq


def key_of(word, tab, keys):
    """给词配一条无调全拼。多音字用 DFS 找一个「词库里已存在的键」优先。"""
    reads = []
    for c in word:
        r = tab.get(c)
        if not r:
            return None
        reads.append(r[:4])
    # 先试首选读音（便宜路径）
    first = "".join(r[0] for r in reads)
    if first in keys:
        return first
    # 再 BFS，最多 400 组组合
    cands = [""]
    for r in reads:
        nxt = []
        for c in cands:
            for x in r:
                nxt.append(c + x)
                if len(nxt) > 400:
                    break
            if len(nxt) > 400:
                break
        cands = nxt
    for c in cands:
        if c in keys:
            return c
    return first


def main():
    d = open(BWCN, "rb").read()
    chars, keys, base_words = load_base()
    tab = load_pinyin_table()
    jieba = load_jieba()
    known_chars = set(chars)

    def cjk(v):
        return 0x4e00 <= v <= 0x9fff

    pos = []
    s = 0
    while True:
        i = d.find(MARK, s)
        if i < 0:
            break
        pos.append(i)
        s = i + 2
    sys.stderr.write("markers: %d\n" % len(pos))

    tokens = []
    stats = collections.Counter()
    for i in pos:
        L = d[i + 2]
        offs = LAYOUT.get(L)
        if not offs:
            stats["skip_len"] += 1
            continue
        if i + 3 + offs[-1] + 2 > len(d):
            continue
        out = []
        ok = True
        for o in offs:
            j = i + 3 + o
            v = int.from_bytes(d[j:j + 2], "little")
            if not cjk(v) or chr(v) not in known_chars:
                ok = False
                break
            out.append(chr(v))
        if not ok:
            stats["bad_chars"] += 1
            continue
        w = "".join(out)
        if len(set(w)) == 1 and L > 2:   # 「哈哈哈」这类先留着，别的整条重复反而降权
            pass
        stats["ok"] += 1
        tokens.append(w)
    sys.stderr.write("parsed tokens: %d %s\n" % (len(tokens), dict(stats)))

    count = collections.Counter(tokens)
    # 字频：池内出现越多的字越"常用"，用来给没有 jieba 频次的词排个代表性
    charf = collections.Counter()
    for w, n in count.items():
        for c in w:
            charf[c] += n
    import math
    # 只导出**现词库没有的新词**：jieba 已有的词本来就在 pinyin.txt 里，
    # 占着 3MB 配额纯属浪费（第一版就是这样，刺桐公园/表面上的 全被 jieba 成语挤掉）。
    base_words_set = set(base_words.keys())
    raw = {}
    skipped_known = 0
    for w, n in count.items():
        if w in base_words_set:
            skipped_known += 1
            continue
        f = jieba.get(w)
        if f:
            # jieba 里有但现词库没有（被 40 词/键的上限砍掉了）：优先补回来
            raw[w] = f * (1.0 + 0.15 * (n - 1))
        else:
            typ = sum(math.log(1.0 + charf[c]) for c in w) / len(w)
            raw[w] = (BASE_BY_LEN.get(len(w), 80) * (1.0 + 0.3 * (n - 1))) * (0.4 + 0.12 * typ)
    sys.stderr.write("skipped (already in dict): %d, new: %d\n" % (skipped_known, len(raw)))
    # 已有词库里的词也算候选（补频次用），但不重复输出
    rows = []
    for w, f in raw.items():
        rows.append((f, w))
    rows.sort(key=lambda x: (-x[0], x[1]))

    # 归一化：按排名线性映射到 1..65535（jieba 频次跨度太大，直接压缩更好用）
    # 配额：词条池里 3 字词占绝对多数（9.7 万），不设配额会被 3 字词吃满整个 3MB，
    # 4 字成语/地名（219 条）几乎全被挤掉。按字数分摊。
    QUOTA = {2: 9000, 3: 72000, 4: 36000, 5: 3000}
    per_len = collections.Counter()
    picked = []
    for f, w in rows:
        L = len(w)
        if L not in QUOTA:
            continue
        if per_len[L] >= QUOTA[L]:
            continue
        per_len[L] += 1
        picked.append((f, w))
    sys.stderr.write("picked by len: %s\n" % dict(sorted(per_len.items())))
    picked.sort(key=lambda x: (-x[0], x[1]))
    n = len(picked)
    lines = []
    total = 0
    kept = 0
    for idx, (f, w) in enumerate(picked):
        py = key_of(w, tab, keys)
        if not py:
            continue
        norm = min(65535, int(65535 * (1.0 - idx / max(n - 1, 1))) + 1)
        line = "%s\t%s\t%d\n" % (py, w, norm)
        b = len(line.encode("utf-8"))
        if total + b > MAX_BYTES:
            break
        lines.append(line)
        total += b
        kept += 1

    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w", encoding="utf-8") as f:
        f.write("# 从微信输入法 bwcn.bin 词条池抽取（结构见 docs/wetype-dict.md）\n")
        f.write("# 格式: <无调全拼>\\t<词>\\t<频次 1..65535>\\n")
        f.writelines(lines)
    sys.stderr.write("wrote %s  %.2f MB  words=%d\n" % (OUT, total / 1048576.0, kept))
    lens = collections.Counter(len(w) for _, w in picked[:kept])
    sys.stderr.write("length dist: %s\n" % dict(sorted(lens.items())))


if __name__ == "__main__":
    main()
