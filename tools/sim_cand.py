#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""候选排序命令行复刻（不开设备就能验证 PinyinEngine 的输出）。

用法：
    python3 tools/sim_cand.py bzd            # 打印 bzd 的 top 12
    python3 tools/sim_cand.py bzd 24         # 指定条数
    python3 tools/sim_cand.py --batch        # 跑验收码表
    python3 tools/sim_cand.py bzd --scheme flypy   # 双拼（先还原成全拼）

打分逻辑与 app/src/main/java/com/eta/ime/pinyin/PinyinEngine.kt 一一对应：
    score = 1e6/(1 + 键行号 + 行内位置*8) * (1 + 0.05*min(字数-1,4)) * 用户记忆加权
分层：用户记忆置顶 > 精确全拼 > 简拼(首字母==) > 简拼前缀 > 前缀补全 > 同音字兜底
"""
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(ROOT, "app/src/main/assets")

SYLLABLES = set("""
a ai an ang ao ba bai ban bang bao bei ben beng bi bian biao bie bin bing bo bu ca cai can cang cao
ce cen ceng cha chai chan chang chao che chen cheng chi chong chou chu chua chuai chuan chuang chui
chun chuo ci cong cou cu cuan cui cun cuo da dai dan dang dao de dei den deng di dia dian diao die
ding diu dong dou du duan dui dun duo e ei en eng er fa fan fang fei fen feng fiao fo fou fu ga gai
gan gang gao ge gei gen geng gong gou gu gua guai guan guang gui gun guo ha hai han hang hao he hei
hen heng hm hng hong hou hu hua huai huan huang hui hun huo ji jia jian jiang jiao jie jin jing jiong
jiu ju juan jue jun ka kai kan kang kao ke kei ken keng kong kou ku kua kuai kuan kuang kui kun kuo la
lai lan lang lao le lei len leng li lia lian liang liao lie lin ling liu lo long lou lu luan lue lun
luo m ma mai man mang mao me mei men meng mi mian miao mie min ming miu mo mou mu n na nai nan nang nao
ne nei nen neng ng ni nia nian niang niao nie nin ning niu nong nou nu nuan nue nun nuo o ou pa pai pan
pang pao pei pen peng pi pian piao pie pin ping po pou pu qi qia qian qiang qiao qie qin qing qiong qiu
qu quan que qun ran rang rao re ren reng ri rong rou ru rua ruan rui run ruo sa sai san sang sao se sen
seng sha shai shan shang shao she shei shen sheng shi shou shu shua shuai shuan shuang shui shun shuo si
song sou su suan sui sun suo ta tai tan tang tao te tei teng ti tian tiao tie ting tong tou tu tuan tui
tun tuo wa wai wan wang wei wen weng wo wu xi xia xian xiang xiao xie xin xing xiong xiu xu xuan xue xun
ya yan yang yao ye yi yin ying yo yong you yu yuan yue yun za zai zan zang zao ze zei zen zeng zha zhai
zhan zhang zhao zhe zhei zhen zheng zhi zhong zhou zhu zhua zhuai zhuan zhuang zhui zhun zhuo zi zong
zou zu zuan zui zun zuo
""".split())
SYL_MAX = 6
# 音节前缀集：复刻 Kotlin 里 sylRoot 字符 trie 的「无路可走就 break」行为
SYL_PREFIX = set()
for _s in SYLLABLES:
    for _i in range(1, len(_s) + 1):
        SYL_PREFIX.add(_s[:_i])


def initials_of(key):
    """把拼音键切回音节取首字母，返回**一条**首字母串（最长音节优先的 DFS）。

    与 PinyinEngine.initialsOf 逐行对应：
      - zenmeyang -> zen-me-yang -> zmy
      - xian       -> xian         -> x（xi+an 的歧义不再单列，靠「简拼前缀」层兜住）
    """
    n = len(key)
    if n == 0 or n > 24:
        return None
    out = []

    def dfs(pos):
        if pos == n:
            return len(out) > 0
        ends = []
        i = pos
        while i < n and i - pos < SYL_MAX:
            if key[pos:i + 1] not in SYL_PREFIX:
                break
            i += 1
            if key[pos:i] in SYLLABLES:
                ends.append(i)
        for end in reversed(ends):
            out.append(key[pos])
            if dfs(end):
                return True
            out.pop()
        return False

    return "".join(out) if dfs(0) else None


def load():
    dict_ = {}
    order = []
    rank = {}
    for raw in open(os.path.join(ASSETS, "pinyin.txt"), encoding="utf-8"):
        if raw.startswith("#"):
            continue
        p = raw.split()
        if len(p) < 2:
            continue
        k = p[0]
        rank[k] = len(order)
        order.append(k)
        dict_[k] = p[1:]
    # 简拼索引（首字母串 -> [键]）；每个键只收一条首字母串，与引擎的 initCodes 平行数组一致
    init = {}
    for k in order:
        c = initials_of(k)
        if c:
            init.setdefault(c, []).append(k)
    for c in init:
        init[c].sort(key=lambda k: rank[k])
    return dict_, rank, init, order


DICT, RANK, INIT, ORDER = load()
SORTED = sorted(ORDER)
INIT_CODES = sorted(INIT.keys())


def load_shuangpin():
    t, pref = {}, {}
    path = os.path.join(ASSETS, "shuangpin.txt")
    if not os.path.exists(path):
        return t, pref
    for raw in open(path, encoding="utf-8"):
        p = raw.rstrip("\n").split("\t")
        if len(p) < 3:
            continue
        s, code = p[0], p[1].lower()
        syl = [x for x in p[2].split(",") if x]
        t.setdefault(s, {})[code] = syl
        pref.setdefault(s, {}).setdefault(code[0], []).append(code)
    return t, pref


T, PREF = load_shuangpin()


def decode(scheme, code):
    t = T.get(scheme)
    if not t:
        return [code]
    i = 0
    parts = []
    while i < len(code):
        two = code[i:i + 2]
        if two in t:
            parts.append(t[two]); i += 2; continue
        one = code[i:i + 1]
        if one in t:
            parts.append(t[one]); i += 1; continue
        pr = PREF.get(scheme, {}).get(one[0])
        if not pr:
            return [code]
        syl = []
        for c in pr:
            for s in t.get(c, []):
                if s not in syl:
                    syl.append(s)
        if not syl:
            return [code]
        parts.append(syl); i = len(code)
    acc = [""]
    for p in parts:
        nxt = []
        for a in acc:
            for s in p:
                nxt.append(a + s)
                if len(nxt) >= 48:
                    break
        acc = nxt
        if len(acc) >= 48:
            break
    return acc


def score(rank, pos, word, code, memory):
    freq = 1e6 / (1.0 + rank + pos * 8.0)
    len_w = 1.0 + 0.05 * min(len(word) - 1, 4)
    b = memory.get((code, word), 0) if memory else 0
    user_w = 3.0 + min(b, 5) * 1.2 if b > 0 else 1.0
    return freq * len_w * user_w


def prefix_keys(pre):
    import bisect
    i = bisect.bisect_left(SORTED, pre)
    out = []
    while i < len(SORTED) and SORTED[i].startswith(pre):
        out.append(SORTED[i])
        i += 1
        if len(out) >= 500:
            break
    return out


def collect_initials(code, exact, hits, memory):
    """收集首字母命中；exact=True 表示首字母串完全相同，False 表示以 code 开头（前缀）。

    与引擎 collectInitials 对齐：最多扫 400 个索引项，每个拼音键贡献前 3 个词，
    跳过 key == code（那是精确层的事）。
    """
    if len(code) > 6:
        return
    allc = INIT_CODES
    if exact:
        keys = INIT.get(code) or []
    else:
        import bisect
        j = bisect.bisect_left(allc, code)
        keys = []
        guard = 0
        while j < len(allc) and guard < 400:
            c = allc[j]
            if not c.startswith(code):
                break
            keys.extend(INIT[c])
            j += 1
            guard += 1
    for k in keys[:400]:
        if k == code:
            continue
        words = DICT.get(k)
        if not words:
            continue
        for pos, w in enumerate(words[:3]):
            hits.append((score(RANK[k], pos, w, code, memory), w))


def candidates(code, limit=12, memory=None, scheme="qp"):
    if scheme != "qp":
        alts = decode(scheme, code)
        if alts:
            alts = sorted(alts, key=lambda a: RANK.get(a, 1 << 30))
            lists = [candidates(a, min(limit, 8), memory) for a in alts[:8]]
            out = []
            seen = set()
            rnd = 0
            while len(out) < limit and rnd < min(limit, 8):
                added = False
                for l in lists:
                    if rnd < len(l):
                        w = l[rnd]
                        if w not in seen:
                            seen.add(w); out.append(w); added = True
                        if len(out) >= limit:
                            return out
                if not added:
                    break
                rnd += 1
            return out
    out, seen = [], set()
    # 0) 用户记忆置顶
    if memory:
        for (c, w), n in sorted(memory.items(), key=lambda x: (-x[1], x[0][1])):
            if c == code and w not in seen:
                seen.add(w); out.append(w)
                if len(out) >= limit:
                    return out
    # 1) 精确：整串拼音 == 词的全拼，前 32 条（与引擎 rankQuery 一致）
    exact_words = DICT.get(code, [])
    shown = 0
    for w in exact_words[:32]:
        if len(out) >= limit:
            return out
        if w not in seen:
            seen.add(w); out.append(w)
        shown += 1
    # 2+3) 简拼
    hits = []
    collect_initials(code, True, hits, memory)
    if 2 <= len(code) <= 6:
        collect_initials(code, False, hits, memory)
    hits.sort(key=lambda x: -x[0])
    for _, w in hits:
        if len(out) >= limit:
            return out
        if w not in seen:
            seen.add(w); out.append(w)
    # 4) 前缀
    ph = []
    for k in prefix_keys(code):
        if k == code:
            continue
        words = DICT.get(k)
        if not words:
            continue
        ph.append((score(RANK[k], 0, words[0], code, memory), words[0]))
        if len(ph) >= 400:
            break
    ph.sort(key=lambda x: -x[0])
    for _, w in ph:
        if len(out) >= limit:
            return out
        if w not in seen:
            seen.add(w); out.append(w)
    # 5) 同音字兜底
    for w in exact_words[shown:]:
        if len(out) >= limit:
            break
        if w not in seen:
            seen.add(w); out.append(w)
    # 6) 分段兜底：整串查不到词时切成两段拼起来（jintiantianqi -> 今天天气）
    if not out:
        cands = []
        n = len(code)
        for i in range(1, n):
            a = DICT.get(code[:i])
            b = DICT.get(code[i:])
            if not a or not b:
                continue
            lw, rw = a[0], b[0]
            w = lw + rw
            if 2 <= len(w) <= 10:
                cands.append((score(RANK[code[:i]], 0, lw, code, memory) +
                              score(RANK[code[i:]], 0, rw, code, memory), w))
        cands.sort(key=lambda x: -x[0])
        for _, w in cands:
            if len(out) >= limit:
                break
            if w not in seen:
                seen.add(w); out.append(w)
    return out or [code]


BATCH = [
    ("bzd", "不知道"), ("nh", "你好"), ("wsm", "为什么"), ("zmy", "怎么样"),
    ("hd", "好的"), ("ms", "没事"), ("ky", "可以"), ("xx", "谢谢"),
    ("mwt", "没问题"), ("qs", "确实"), ("hh", "哈哈"), ("nn", "嗯嗯"),
    ("nzd", None), ("zm", "在吗"), ("bhys", "不好意思"), ("xkl", "辛苦了"),
]


def main():
    args = [a for a in sys.argv[1:]]
    scheme = "qp"
    if "--scheme" in args:
        i = args.index("--scheme")
        scheme = args[i + 1]
        del args[i:i + 2]
    if not args or args[0] in ("--batch", "-b"):
        print("码      top12")
        ok = 0
        for code, want in BATCH:
            top = candidates(code, 12, None, scheme)
            mark = ""
            if want:
                hit = want in top[:3]
                ok += 1 if hit else 0
                mark = "  [%s %s]" % ("OK" if hit else "MISS", want)
            print("%-6s %s%s" % (code, " ".join(top), mark))
        print("\n首三命中: %d/%d" % (ok, len([1 for _, w in BATCH if w])))
        return
    code = args[0].lower()
    limit = int(args[1]) if len(args) > 1 else 12
    top = candidates(code, limit, None, scheme)
    print("code=%s scheme=%s -> %d 条" % (code, scheme, len(top)))
    for i, w in enumerate(top, 1):
        print("%2d. %s" % (i, w))


if __name__ == "__main__":
    main()
