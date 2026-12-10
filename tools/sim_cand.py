import sys, json

ROOT = "/workspace/eta-ime/app/src/main/assets/"

def load_dict():
    d, order, rank = {}, [], {}
    for raw in open(ROOT + "pinyin.txt", encoding="utf-8"):
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        p = line.split()
        if len(p) < 2:
            continue
        py = p[0].lower()
        if py not in d:
            rank[py] = len(order)
            order.append(py)
            d[py] = []
        for w in p[1:]:
            if w and w not in d[py]:
                d[py].append(w)
    return d, order, rank

def load_schemes():
    t, pref = {}, {}
    for raw in open(ROOT + "shuangpin.txt", encoding="utf-8"):
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        p = line.split("\t")
        if len(p) < 3:
            continue
        s, code = p[0], p[1].lower()
        syl = [x for x in p[2].split(",") if x]
        t.setdefault(s, {})[code] = syl
        pref.setdefault(s, {}).setdefault(code[0], []).append(code)
    return t, pref

DICT, ORDER, RANK = load_dict()
T, PREF = load_schemes()
SORTED = sorted(ORDER)

def prefix_keys(pre):
    out = []
    # simple scan-based bisect
    import bisect
    i = bisect.bisect_left(SORTED, pre)
    while i < len(SORTED) and SORTED[i].startswith(pre):
        out.append(SORTED[i])
        i += 1
    return out

def candidates_qp(py, limit=24):
    out = []
    seen = set()
    def add(x):
        if x not in seen and len(out) < limit:
            seen.add(x); out.append(x); return True
        return False
    exact = DICT.get(py)
    if exact:
        for w in exact[:6]:
            add(w)
    if len(out) < limit:
        hits = []
        for k in prefix_keys(py):
            if k == py: continue
            lst = DICT.get(k)
            if not lst: continue
            hits.append((RANK.get(k, 1 << 30), lst[0]))
            if len(hits) >= 500: break
        hits.sort()
        for _, w in hits:
            if not add(w) and len(out) >= limit: break
    if exact:
        for w in exact[6:]:
            if not add(w): break
    return out

def decode(scheme, code):
    t = T.get(scheme)
    if not t: return [code]
    i = 0; parts = []
    while i < len(code):
        two = code[i:i+2]
        if two in t:
            parts.append(t[two]); i += 2; continue
        one = code[i:i+1]
        if one in t:
            parts.append(t[one]); i += 1; continue
        pref = PREF.get(scheme, {}).get(one[0])
        if not pref: return [code]
        sylls = []
        for c in pref:
            for s in t.get(c, []):
                if s not in sylls: sylls.append(s)
        if not sylls: return [code]
        parts.append(sylls); i = len(code)
    acc = [""]
    for p in parts:
        nxt = []
        for a in acc:
            for s in p:
                nxt.append(a + s)
                if len(nxt) >= 48: break
        acc = nxt
        if len(acc) >= 48: break
    return acc

def candidates(code, scheme="mspy", limit=24):
    alts = decode(scheme, code)
    ordered = sorted(alts, key=lambda a: RANK.get(a, 1 << 30))
    return ordered

if __name__ == "__main__":
    code = sys.argv[1] if len(sys.argv) > 1 else "l"
    sch = sys.argv[2] if len(sys.argv) > 2 else "mspy"
    alts = candidates(code, sch)
    print("alts(%d): %s" % (len(alts), " ".join(alts)))
    for a in alts[:12]:
        print("  %-8s rank=%-6s %s" % (a, RANK.get(a), " ".join(candidates_qp(a, 10))))