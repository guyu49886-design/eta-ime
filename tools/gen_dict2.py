#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""生成最终 assets/pinyin.txt。

输入：
  * jieba dict.txt           词 + 真实词频（原始 8.6 万键的来源）
  * pinyin-data             汉字读音（多音字按出现顺序）
  * assets/pinyin.txt       当前词库（保留其键集合与单字表）
  * tools/data/wetype_words.txt 从微信输入法 bwcn.bin 抽出的词 + 频次
                              （构建期输入，不放 assets/，否则会被打进 APK）

输出：
  * assets/pinyin.txt       <无调拼音> <候选词 空格分隔，高频在前>
  * 每行一个键，行序 = 该键最强词的频次序（PinyinEngine 用行号当"词频"代理）

合并规则：
  1. 微信词库里的词按频次插入到对应拼音键，jieba 没有的词给一个"次高频"档位，
     不能直接拿它的 1..65535 和 jieba 的原始频次比（jieba 高频词是十万级）；
  2. 口语高频词（不知道/没事/在吗/行吧/嗯嗯…）强制置顶，这些是聊天场景的第一候选，
     jieba 词频反映的是新闻语料，跟手机输入法的手感不是一回事；
  3. 全部候选按 (分数, 词) 排序后写盘，超出体积预算时从全局最低分开始丢，
     但每个键至少保留 1 个词（不然前缀/简拼会断）。
"""
import collections
import os
import re
import sys
import unicodedata

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(ROOT, "app/src/main/assets")
BASE = os.path.join(ASSETS, "pinyin.txt")
# 构建期输入，不进 APK：放 tools/data/ 下（assets/ 里会被 aapt2 打进包）
WETYPE = os.path.join(ROOT, "tools/data/wetype_words.txt")
OUT = BASE
JIEBA = os.path.join(ROOT, "tools/dict-cache/jieba-dict.txt")
PINYIN = os.path.join(ROOT, "tools/dict-cache/pinyin-data.txt")

MAX_BYTES = 4 * 1024 * 1024 - 4096
PER_KEY_MAX = 40        # 单音节键（同音字多，留厚一点）
PER_KEY_MAX_LONG = 16   # 多音节键：第 17 个候选之后基本没人翻到

# 聊天/口语高频：强制置顶，分数压过一切 jieba 词
COLLOQUIAL = [
    "不知道", "没事", "好的", "在吗", "可以", "谢谢", "怎么样", "为什么",
    "什么时候", "不好意思", "行吧", "确实", "没问题", "辛苦了", "哈哈", "嗯嗯",
    "你好", "谢谢啦", "知道了", "明白了", "好的吧", "在不在", "对不起", "没关系",
    "不错", "真的", "是的", "对的", "不要", "怎么样啊", "怎么办", "加油",
    "再见", "晚安", "早上好", "你好吗", "我爱你", "我喜欢你",
]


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
                if t and re.fullmatch(r"[a-z]{1,6}", t) and t not in reads:
                    reads.append(t)
            if reads:
                tab[ch] = reads
    return tab


def key_of(word, tab):
    out = []
    for c in word:
        r = tab.get(c)
        if not r:
            return None
        out.append(r[0])
    return "".join(out)


def main():
    tab = load_pinyin_table()
    jieba = {}
    with open(JIEBA, encoding="utf-8") as f:
        for line in f:
            p = line.split()
            if len(p) >= 2:
                try:
                    jieba[p[0]] = int(p[1])
                except ValueError:
                    pass

    # 现有词库：键 -> 词（顺序有意义），同时记下键序
    base_bucket = collections.OrderedDict()
    with open(BASE, encoding="utf-8") as f:
        for raw in f:
            if raw.startswith("#"):
                continue
            p = raw.split()
            if len(p) < 2:
                continue
            base_bucket.setdefault(p[0], []).extend(p[1:])

    wetype = []
    with open(WETYPE, encoding="utf-8") as f:
        for raw in f:
            if raw.startswith("#"):
                continue
            p = raw.strip().split("\t")
            if len(p) < 3:
                continue
            try:
                fr = int(p[2])
            except ValueError:
                continue
            wetype.append((p[0], p[1], fr))
    sys.stderr.write("base keys=%d  wetype rows=%d\n" % (len(base_bucket), len(wetype)))

    # ---- 打分：统一用 jieba 的原始词频量级（十万级）----------------------
    # 关键：**不能**拿"旧词库行内位置"当频次。旧文件是 jieba 按词频写出来的，
    # 位置只是排序结果；把 1e6/(pos+1) 当分数会让每个键的第一个词都变成 1e6，
    # 排序直接退化成按拼音字母序（第一版就踩了这个坑：在建排在再见前面）。
    bucket = collections.defaultdict(dict)

    # 1) 旧词库里的词：有 jieba 频次就用真实频次，没有的给 30 分垫底（保留可用性）
    carried = 0
    for k, ws in base_bucket.items():
        for w in ws:
            if not w:
                continue
            jf = jieba.get(w, 0)
            score = jf if jf > 0 else 30.0
            bucket[k][w] = max(bucket[k].get(w, 0.0), score)
            carried += 1

    # 2) jieba 全量词表：把旧词库漏掉的常用词补回来（旧库每键最多存 40 个，砍掉过）
    jieba_added = 0
    for w, jf in jieba.items():
        if not (1 <= len(w) <= 4):
            continue
        if not all("\u4e00" <= c <= "\u9fa5" for c in w):
            continue
        py = key_of(w, tab)
        if not py:
            continue
        if w in bucket[py]:
            continue
        bucket[py][w] = float(jf)
        jieba_added += 1

    # 3) 微信词库：jieba 有的按 1.15 倍确认（"确实常打"），没有的落 45..145 的低档
    #    为什么不按它的 1..65535 频次排：抽取脚本里的频次是**位次归一化**的产物，
    #    只保留了相对次序，绝对量级没有意义（词典里排第一的是「上夼/搋子」这种生僻词）。
    #    所以只给一个"比兜底 30 分高一档"的位置：生僻/专名不会顶掉 jieba 里的常用词，
    #    但它自己的键上仍然是第一候选（否则抽出来也白抽）。
    added = 0
    for py, w, fr in wetype:
        if not py or not w:
            continue
        jf = jieba.get(w, 0)
        if jf > 0:
            score = jf * 1.15
        else:
            base = 45.0 + fr / 65535.0 * 100.0
            base *= {2: 1.0, 3: 0.95, 4: 0.75, 5: 0.6}.get(len(w), 0.5)
            score = base
        cur = bucket[py].get(w)
        if cur is None or score > cur:
            bucket[py][w] = score
        added += 1
    sys.stderr.write("carried=%d jieba_added=%d wetype=%d\n" % (carried, jieba_added, added))

    # 口语词：塞进它自己的拼音键并给最高分
    miss = []
    for w in COLLOQUIAL:
        py = key_of(w, tab)
        if not py:
            miss.append(w)
            continue
        bucket[py][w] = 3e6 + 1e6 / (len(w))
    if miss:
        sys.stderr.write("colloquial without pinyin: %s\n" % miss)

    # 4) 单字去噪：只统计「出现在多字词里」的字（jieba 词表 + 微信词表）。
    #    支持度为 0 的单字基本是 jieba 从 GBK 乱码里混进来的假字（銆 6982、紝 11651、
    #    殑 6399…），它们会在「mo / ku / ren」这种常用音节上直接顶掉真字。
    #    不删（极生僻字仍然可查），只压到 1 分排到本键最后。
    sup = collections.Counter()
    for w in jieba:
        if len(w) >= 2 and all("\u4e00" <= c <= "\u9fa5" for c in w):
            for c in set(w):
                sup[c] += 1
    for _py, w, _fr in wetype:
        if len(w) >= 2:
            for c in set(w):
                sup[c] += 1
    demoted = 0
    for _k, m in bucket.items():
        for w in m:
            if len(w) == 1 and sup[w] <= 0:
                m[w] = 1.0
                demoted += 1
    sys.stderr.write("demoted single chars=%d\n" % demoted)

    # 排序：键内按分数降序；键间按最强词分数降序
    rows = []
    for k, m in bucket.items():
        cap = PER_KEY_MAX if len(k) <= 6 else PER_KEY_MAX_LONG
        items = sorted(m.items(), key=lambda x: (-x[1], x[0]))[:cap]
        if items:
            rows.append((items[0][1], k, items))
    rows.sort(key=lambda x: (-x[0], x[1]))
    sys.stderr.write("keys=%d\n" % len(rows))

    HEADER = ["# EtaIME 拼音词库（自动生成，勿手改）\n",
              "# 词表: jieba dict.txt (MIT) + 微信输入法 bwcn.bin 抽取 | 读音: pinyin-data (MIT)\n",
              "# 格式: <无调拼音> <候选词，高频在前>；行序 = 全局词频序\n"]
    # 逐行写：按「键最强词的字数」分类给配额。
    # 只按全局分数排队的话，4 字成语/地名会被 2、3 字词整体挤掉（第一版就是这样，
    # 刺桐公园/庐阳区 全丢），所以按类分预算，用不完的顺延给后面一类。
    CLS_BUDGET = {1: 220_000, 2: 800_000, 3: 1_220_000, 4: 1_560_000, 5: 300_000}
    used = sum(len(x.encode("utf-8")) for x in HEADER)
    lines = list(HEADER)
    kept_words = 0
    kept_keys = 0
    spill = 0
    for cls in (1, 2, 3, 4, 5):
        budget = CLS_BUDGET.get(cls, 400_000) + spill
        cls_used = 0
        for best, k, items in rows:
            if len(items[0][0]) != cls:
                continue
            # 每键至少 1 个词；体积不够就整条跳过（不写半行）
            while True:
                line = k + " " + " ".join(w for w, _ in items) + "\n"
                b = len(line.encode("utf-8"))
                if used + b <= MAX_BYTES and cls_used + b <= budget:
                    lines.append(line)
                    used += b
                    cls_used += b
                    kept_words += len(items)
                    kept_keys += 1
                    break
                if len(items) <= 1:
                    break
                items = items[:-1]
        spill = max(0, budget - cls_used)
    with open(OUT, "w", encoding="utf-8") as f:
        f.writelines(lines)
    sys.stderr.write("wrote %s  %.2f MB  keys=%d words=%d (wetype rows merged %d)\n"
                     % (OUT, used / 1048576.0, len(lines) - 3, kept_words, added))


if __name__ == "__main__":
    main()
