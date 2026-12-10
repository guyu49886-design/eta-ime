#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""复核 bwcn.bin 的结构数字（只读）：标记计数、各字数命中率、UTF-16LE 假阳性。

这些数字就是 docs/wetype-dict.md 里的证据；改名/挪动 bwcn.bin 后重跑即可复核。

用法：python3 tools/verify_wetype.py [/path/to/bwcn.bin]
"""
import collections
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
BWCN = sys.argv[1] if len(sys.argv) > 1 else "/data/local/tmp/eta/wt/assets/config/beta/bwcn.bin"
DICT = os.path.join(ROOT, "app/src/main/assets/pinyin.txt")
MARK = b"\x50\x01"
# 反解出来的字符偏移（相对「长度字节之后」），见 docs/wetype-dict.md §2
LAYOUT = {2: (0, 2), 3: (0, 2, 5), 4: (0, 2, 5, 7), 5: (0, 2, 5, 7, 9)}


def main():
    if not os.path.exists(BWCN):
        sys.exit("bwcn.bin not found: %s" % BWCN)
    d = open(BWCN, "rb").read()
    print("size=%d (%.1f MB)" % (len(d), len(d) / 1048576))
    print("header=%s" % d[:16].hex(" "))
    print("ascii=%r u32le=%d" % (d[:2].decode("ascii", "replace"), int.from_bytes(d[2:6], "little")))

    # 常用字集合：词库里出现过的字（抽取脚本的 known_chars 口径）
    chars = collections.Counter()
    words = set()
    with open(DICT, encoding="utf-8") as f:
        for raw in f:
            if raw.startswith("#"):
                continue
            p = raw.split()
            if len(p) < 2:
                continue
            for w in p[1:]:
                words.add(w)
                for c in w:
                    chars[c] += 1
    known = set(chars)
    print("dict chars=%d words=%d" % (len(known), len(words)))

    pos = []
    s = 0
    while True:
        i = d.find(MARK, s)
        if i < 0:
            break
        pos.append(i)
        s = i + 2
    print("markers(0x5001)=%d" % len(pos))

    per = collections.Counter()
    ok_by_len = collections.Counter()
    ok_tokens = []
    for i in pos:
        L = d[i + 2]
        per[L] += 1
        offs = LAYOUT.get(L)
        if not offs or i + 3 + offs[-1] + 2 > len(d):
            continue
        out = []
        good = True
        for o in offs:
            v = int.from_bytes(d[i + 3 + o:i + 3 + o + 2], "little")
            if not (0x4e00 <= v <= 0x9fff) or chr(v) not in known:
                good = False
                break
            out.append(chr(v))
        if good:
            ok_by_len[L] += 1
            ok_tokens.append("".join(out))
    print("len histogram: %s" % dict(sorted(per.items())[:12]))
    for L in sorted(LAYOUT):
        print("  L=%d markers=%d ok=%d hit=%.1f%%" % (
            L, per[L], ok_by_len[L], 100.0 * ok_by_len[L] / max(per[L], 1)))
    print("parsed tokens=%d uniq=%d dup=%d" % (
        len(ok_tokens), len(set(ok_tokens)), len(ok_tokens) - len(set(ok_tokens))))
    print("samples: %s" % " ".join(ok_tokens[:12]))

    buckets = collections.Counter(p >> 20 for p in pos)
    print("markers per 1MB: %s" % dict(sorted(buckets.items())))

    # UTF-16LE 全量解码的假阳性：汉字比例高，但组不成词
    txt = d.decode("utf-16le", "ignore")
    cjk = [c for c in txt if "\u4e00" <= c <= "\u9fff"]
    print("utf16le chars=%d cjk=%d (%.1f%%)" % (len(txt), len(cjk), 100.0 * len(cjk) / len(txt)))
    common = [c for c in cjk if c in known]
    print("  in dict chars=%d (%.1f%%)" % (len(common), 100.0 * len(common) / max(len(cjk), 1)))
    pairs = collections.Counter()
    for a, b in zip(cjk, cjk[1:]):
        pairs[a + b] += 1
    real = sum(1 for w in pairs if w in words)
    print("  bigrams distinct=%d in_dict=%d (%.2f%%)" % (
        len(pairs), real, 100.0 * real / max(len(pairs), 1)))
    print("  top bigrams: %s" % " ".join(w for w, _ in pairs.most_common(12)))

    new = [w for w in set(ok_tokens) if w not in words]
    print("parsed uniq not in dict=%d (%.1f%%)" % (
        len(new), 100.0 * len(new) / max(len(set(ok_tokens)), 1)))
    print("  new samples: %s" % " ".join(new[:20]))


if __name__ == "__main__":
    main()
