#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""用白霜拼音（rime-frost）的 Rime 词库重建 Eta 引擎的 pinyin.txt。

输入（tools/data/rime-frost/，用 ghfast.top / cdn.jsdelivr.net 下载）：
  cn_dicts/8105.dict.yaml     单字表，带真实字频
  cn_dicts/base.dict.yaml     高质量语料重统计的主词库
  cn_dicts/ext.dict.yaml      扩展词库（专名/长尾），按权重阈值裁剪
  cn_dicts/others.dict.yaml   多音/异读补充

Rime 行格式（实证）：  词<TAB>音节 音节<TAB>权重
Eta 行格式：           无调拼音键<TAB>词1 词2 ...   行序 = 全局词频序

裁剪口径（为什么砍）：
  * 键最高权重 < KEY_MIN 的整键丢掉 —— 这些是「几乎不可能有人打」的生僻组合，
    每个键只占一个 HashMap 槽，键数直接决定引擎内存；
  * 每键最多 CAP 个候选 —— 候选栏首屏只有十来个，后面的永远看不到；
  * ü 音节双写（lv->lu / nv->nu …）：主流输入法两种打法都出字，
    微信词库只收 lu，白霜只收 lv，双写才能两边都打得出「绿」。
"""
import os
import re
import sys
from collections import defaultdict

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "tools", "data", "rime-frost")
OUT = os.path.join(ROOT, "app", "src", "main", "assets", "pinyin.txt")

KEY_MIN = 15      # 整键最高权重低于此值就丢掉
CAP = 16          # 每键最多保留候选数
EXT_MIN = 20      # 扩展词库的最低单词权重
MAX_WORD_LEN = 12

HAN = re.compile(r"^[\u4e00-\u9fff]+$")
LATIN = re.compile(r"^[A-Za-z]+$")
# ü 音节的连写键 -> 主流输入法的 u 写法
V_MAP = (("lv", "lu"), ("nv", "nu"))


def load(fn, key2, min_w):
    path = os.path.join(SRC, fn)
    if not os.path.exists(path):
        print(f"  跳过 {fn}（不存在）")
        return 0
    lines = open(path, encoding="utf-8").read().split("\n")
    try:
        start = lines.index("...") + 1
    except ValueError:
        start = 0
    n = 0
    for line in lines[start:]:
        if not line or line.startswith("#"):
            continue
        t = line.split("\t")
        if len(t) < 3:
            continue
        word, py, w = t[0].strip(), t[1].strip(), t[2].strip()
        if not word or not py or not w.isdigit():
            continue
        if len(word) > MAX_WORD_LEN:
            continue
        if not (HAN.match(word) or LATIN.match(word)):
            continue
        key = py.replace(" ", "").lower()
        if not re.fullmatch(r"[a-z]+", key):
            continue
        weight = max(1, int(w))
        if weight < min_w:
            continue
        d = key2[key]
        if word not in d or weight > d[word]:
            d[word] = weight
        n += 1
    return n


def main():
    key2 = defaultdict(dict)
    print("读取 Rime 词库：")
    for fn, minw in (("8105.dict.yaml", 0), ("base.dict.yaml", 0),
                     ("others.dict.yaml", 0), ("ext.dict.yaml", EXT_MIN)):
        n = load(fn, key2, minw)
        print(f"  {fn:20s} {n:7d} 行")

    # 整键裁剪：最高权重太低的键整条丢掉
    before_keys = len(key2)
    key2 = {k: d for k, d in key2.items() if max(d.values()) >= KEY_MIN}
    print(f"\n整键裁剪：{before_keys:,} -> {len(key2):,}（丢掉最高权重 <{KEY_MIN} 的键）")

    # ü 双写：打 lu 也出「绿」，打 lv 也出
    alias = {}
    for k, d in list(key2.items()):
        a = k
        for v, u in V_MAP:
            if v in a:
                a = a.replace(v, u)
        if a != k:
            alias.setdefault(a, {})
            for w, weight in d.items():
                if w not in alias[a] or weight > alias[a][w]:
                    alias[a][w] = weight
    dup = 0
    for a, d in alias.items():
        tgt = key2.setdefault(a, {})
        for w, weight in d.items():
            if w not in tgt:
                tgt[w] = weight
                dup += 1
    print(f"ü 双写：新增 {dup:,} 个 (键,词) 组合")

    rows = []
    total = 0
    for k, d in key2.items():
        items = sorted(d.items(), key=lambda kv: (-kv[1], kv[0]))[:CAP]
        total += len(items)
        rows.append((items[0][1], k, [w for w, _ in items]))
    rows.sort(key=lambda r: (-r[0], r[1]))

    lines = [
        "# 格式: <无调拼音> <候选词，高频在前>；行序 = 全局词频序",
        "# 来源: 白霜拼音 rime-frost（github.com/gaboolic/rime-frost, GPL-3.0）",
        "#       基础语料含 THUOCL / 现代汉语常用词表 / 腾讯词向量，字频词频为语料重统计",
        "# 生成: tools/merge_frost.py（KEY_MIN=%d CAP=%d EXT_MIN=%d），勿手改" % (KEY_MIN, CAP, EXT_MIN),
    ]
    for _, k, words in rows:
        lines.append(k + " " + " ".join(words))
    text = "\n".join(lines) + "\n"

    out = sys.argv[1] if len(sys.argv) > 1 else OUT
    open(out, "w", encoding="utf-8").write(text)
    mb = len(text.encode("utf-8")) / 1048576
    print(f"\n键数   {len(rows):,}")
    print(f"词条   {total:,}")
    print(f"体积   {mb:.2f} MB  -> {out}")
    print(f"多候选键 {sum(1 for r in rows if len(r[2]) > 1):,}")


if __name__ == "__main__":
    main()
