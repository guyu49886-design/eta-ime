#!/usr/bin/env python3
"""生成 assets/shuangpin.txt：双拼方案码表（全拼音节 -> 双拼按键码，双向）。

六套方案的编码规则来自公开的方案键位图，这里用「把规则写成转换管线、再对音节表跑一遍」
的方式生成码表——不做运行期规则解释，输入法只需查表，体积和速度都最省。

方案：
  flypy   小鹤双拼
  zrm     自然码（Rime 的 double_pinyin）
  mspy    微软双拼（ing 用 ; 键）
  sogou   搜狗双拼（ing 用 ; 键）
  abc     智能 ABC
  ziguang 紫光双拼（ing 用 ; 键）

输出格式（UTF-8，一行一个码）：
    flypy<TAB>ad<TAB>ai
    mspy<TAB>ol<TAB>ai
"""
import os
import re
import sys
import unicodedata

ROOT = "/workspace/eta-ime"
OUT = os.path.join(ROOT, "app/src/main/assets/shuangpin.txt")
CACHE = os.path.join(ROOT, "tools/dict-cache/pinyin-data.txt")

# ---- 各方案转换管线（顺序即语义，derive 会保留原值再派生新值） ----
SCHEMES = {
    "flypy": [
        ("erase", r"^xx$", ""),
        ("derive", r"^([jqxy])u$", r"$1v"),
        ("derive", r"^([aoe])([ioun])$", r"$1$1$2"),
        ("xform", r"^([aoe])(ng)?$", r"$1$1$2"),
        ("xform", r"iu$", "Q"),
        ("xform", r"(.)ei$", r"$1W"),
        ("xform", r"uan$", "R"),
        ("xform", r"[uv]e$", "T"),
        ("xform", r"un$", "Y"),
        ("xform", r"^sh", "U"),
        ("xform", r"^ch", "I"),
        ("xform", r"^zh", "V"),
        ("xform", r"uo$", "O"),
        ("xform", r"ie$", "P"),
        ("xform", r"(.)i?ong$", r"$1S"),
        ("xform", r"ing$|uai$", "K"),
        ("xform", r"(.)ai$", r"$1D"),
        ("xform", r"(.)en$", r"$1F"),
        ("xform", r"(.)eng$", r"$1G"),
        ("xform", r"[iu]ang$", "L"),
        ("xform", r"(.)ang$", r"$1H"),
        ("xform", r"ian$", "M"),
        ("xform", r"(.)an$", r"$1J"),
        ("xform", r"(.)ou$", r"$1Z"),
        ("xform", r"[iu]a$", "X"),
        ("xform", r"iao$", "N"),
        ("xform", r"(.)ao$", r"$1C"),
        ("xform", r"ui$", "V"),
        ("xform", r"in$", "B"),
        ("xlit", "QWR TYUI O P S D F G H J K L Z X C V B N M".replace(" ", ""),
         "qwrt yuiop sdfghjklzxcvbnm".replace(" ", "")),
    ],
    "zrm": [
        ("erase", r"^xx$", ""),
        ("derive", r"^([jqxy])u$", r"$1v"),
        ("derive", r"^([aoe])([ioun])$", r"$1$1$2"),
        ("xform", r"^([aoe])(ng)?$", r"$1$1$2"),
        ("xform", r"iu$", "Q"),
        ("xform", r"[iu]a$", "W"),
        ("xform", r"[uv]an$", "R"),
        ("xform", r"[uv]e$", "T"),
        ("xform", r"ing$|uai$", "Y"),
        ("xform", r"^sh", "U"),
        ("xform", r"^ch", "I"),
        ("xform", r"^zh", "V"),
        ("xform", r"uo$", "O"),
        ("xform", r"[uv]n$", "P"),
        ("xform", r"(.)i?ong$", r"$1S"),
        ("xform", r"[iu]ang$", "D"),
        ("xform", r"(.)en$", r"$1F"),
        ("xform", r"(.)eng$", r"$1G"),
        ("xform", r"(.)ang$", r"$1H"),
        ("xform", r"ian$", "M"),
        ("xform", r"(.)an$", r"$1J"),
        ("xform", r"iao$", "C"),
        ("xform", r"(.)ao$", r"$1K"),
        ("xform", r"(.)ai$", r"$1L"),
        ("xform", r"(.)ei$", r"$1Z"),
        ("xform", r"ie$", "X"),
        ("xform", r"ui$", "V"),
        ("xform", r"(.)ou$", r"$1B"),
        ("xform", r"in$", "N"),
        ("xlit", "QWR TYUI O P S D F G H M J C K L Z X V B N".replace(" ", ""),
         "qwrt yuiop sdfghmjcklzxvbn".replace(" ", "")),
    ],
    "mspy": [
        ("erase", r"^xx$", ""),
        ("derive", r"^([jqxy])u$", r"$1v"),
        ("derive", r"^([aoe].*)$", r"o$1"),
        ("xform", r"^([ae])(.*)$", r"$1$1$2"),
        ("xform", r"iu$", "Q"),
        ("xform", r"[iu]a$", "W"),
        ("xform", r"er$|[uv]an$", "R"),
        ("xform", r"[uv]e$", "T"),
        ("xform", r"v$|uai$", "Y"),
        ("xform", r"^sh", "U"),
        ("xform", r"^ch", "I"),
        ("xform", r"^zh", "V"),
        ("xform", r"uo$", "O"),
        ("xform", r"[uv]n$", "P"),
        ("xform", r"(.)i?ong$", r"$1S"),
        ("xform", r"[iu]ang$", "D"),
        ("xform", r"(.)en$", r"$1F"),
        ("xform", r"(.)eng$", r"$1G"),
        ("xform", r"(.)ang$", r"$1H"),
        ("xform", r"ian$", "M"),
        ("xform", r"(.)an$", r"$1J"),
        ("xform", r"iao$", "C"),
        ("xform", r"(.)ao$", r"$1K"),
        ("xform", r"(.)ai$", r"$1L"),
        ("xform", r"(.)ei$", r"$1Z"),
        ("xform", r"ie$", "X"),
        ("xform", r"ui$", "V"),
        ("derive", r"T$", "V"),
        ("xform", r"(.)ou$", r"$1B"),
        ("xform", r"in$", "N"),
        ("xform", r"ing$", ";"),
        ("xlit", "QWR TYUI O P S D F G H M J C K L Z X V B N".replace(" ", ""),
         "qwrt yuiop sdfghmjcklzxvbn".replace(" ", "")),
    ],
    "sogou": [
        ("erase", r"^xx$", ""),
        ("derive", r"^([jqxy])u$", r"$1v"),
        ("derive", r"^([aoe].*)$", r"o$1"),
        ("xform", r"^([ae])(.*)$", r"$1$1$2"),
        ("xform", r"iu$", "Q"),
        ("xform", r"[iu]a$", "W"),
        ("xform", r"er$|[uv]an$", "R"),
        ("xform", r"[uv]e$", "T"),
        ("xform", r"v$|uai$", "Y"),
        ("xform", r"^sh", "U"),
        ("xform", r"^ch", "I"),
        ("xform", r"^zh", "V"),
        ("xform", r"uo$", "O"),
        ("xform", r"[uv]n$", "P"),
        ("xform", r"(.)i?ong$", r"$1S"),
        ("xform", r"[iu]ang$", "D"),
        ("xform", r"(.)en$", r"$1F"),
        ("xform", r"(.)eng$", r"$1G"),
        ("xform", r"(.)ang$", r"$1H"),
        ("xform", r"ian$", "M"),
        ("xform", r"(.)an$", r"$1J"),
        ("xform", r"iao$", "C"),
        ("xform", r"(.)ao$", r"$1K"),
        ("xform", r"(.)ai$", r"$1L"),
        ("xform", r"(.)ei$", r"$1Z"),
        ("xform", r"ie$", "X"),
        ("xform", r"ui$", "V"),
        ("xform", r"(.)ou$", r"$1B"),
        ("xform", r"in$", "N"),
        ("xform", r"ing$", ";"),
        ("xlit", "QWR TYUI O P S D F G H M J C K L Z X V B N".replace(" ", ""),
         "qwrt yuiop sdfghmjcklzxvbn".replace(" ", "")),
    ],
    "abc": [
        ("erase", r"^xx$", ""),
        ("xform", r"^zh", "A"),
        ("xform", r"^ch", "E"),
        ("xform", r"^sh", "V"),
        ("xform", r"^([aoe].*)$", r"O$1"),
        ("xform", r"ei$", "Q"),
        ("xform", r"ian$", "W"),
        ("xform", r"er$|iu$", "R"),
        ("xform", r"[iu]ang$", "T"),
        ("xform", r"ing$", "Y"),
        ("xform", r"uo$", "O"),
        ("xform", r"uan$", "P"),
        ("xform", r"(.)i?ong$", r"$1S"),
        ("xform", r"[iu]a$", "D"),
        ("xform", r"en$", "F"),
        ("xform", r"eng$", "G"),
        ("xform", r"ang$", "H"),
        ("xform", r"an$", "J"),
        ("xform", r"iao$", "Z"),
        ("xform", r"ao$", "K"),
        ("xform", r"in$|uai$", "C"),
        ("xform", r"ai$", "L"),
        ("xform", r"ie$", "X"),
        ("xform", r"ou$", "B"),
        ("xform", r"un$", "N"),
        ("xform", r"[uv]e$|ui$", "M"),
        ("xlit", "QWE R TYU OPA S D F G H J K L Z X C V B N M".replace(" ", ""),
         "qwertyopasdfghjklzxcvbnm"),
    ],
    "ziguang": [
        ("erase", r"^xx$", ""),
        ("derive", r"^([jqxy])u$", r"$1v"),
        ("xform", r"^([aoe].*)$", r"O$1"),
        ("xform", r"en$", "W"),
        ("xform", r"eng$", "T"),
        ("xform", r"in$|uai$", "Y"),
        ("xform", r"^zh", "U"),
        ("xform", r"^sh", "I"),
        ("xform", r"uo$", "O"),
        ("xform", r"ai$", "P"),
        ("xform", r"^ch", "A"),
        ("xform", r"[iu]ang$", "G"),
        ("xform", r"ang$", "S"),
        ("xform", r"ie$", "D"),
        ("xform", r"ian$", "F"),
        ("xform", r"(.)i?ong$", r"$1H"),
        ("xform", r"er$|iu$", "J"),
        ("xform", r"ei$", "K"),
        ("xform", r"uan$", "L"),
        ("xform", r"ing$", ";"),
        ("xform", r"ou$", "Z"),
        ("xform", r"[iu]a$", "X"),
        ("xform", r"iao$", "B"),
        ("xform", r"ue$|ui$|ve$", "N"),
        ("xform", r"un$", "M"),
        ("xform", r"ao$", "Q"),
        ("xform", r"an$", "R"),
        ("xlit", "W T Y U I O P A G S D F H J K L Z X B N M Q R".replace(" ", ""),
         "wtyuiopagsdfhjklzxbnmqr"),
    ],
}


def load_syllables(path):
    """从 pinyin-data 抽全部无调音节（去重、排序）"""
    pat = re.compile(r"^U\+([0-9A-Fa-f]+):\s*([^#]+)")
    seen = set()
    for line in open(path, encoding="utf-8"):
        m = pat.match(line)
        if not m:
            continue
        for r in m.group(2).split(","):
            s = unicodedata.normalize("NFD", r.strip())
            s = "".join(c for c in s if not unicodedata.combining(c))
            s = s.replace("ü", "v").replace("Ü", "V")
            s = re.sub(r"[^a-z]", "", s.lower())
            if s:
                seen.add(s)
    return sorted(seen)


def _ref(repl):
    """ICU 风格 $1 -> Python re 的 \\1"""
    return re.sub(r"\$(\d)", r"\\\1", repl)


def apply_rules(syll, rules):
    cur = {syll}
    for kind, a, b in rules:
        nxt = set()
        if kind == "xlit":
            # 本文件里 ABCD… 这些占位字母与目标字母同名（Ⓠ->q、Ⓐ->a…），xlit 恒为恒等映射，跳过
            continue
        elif kind == "erase":
            for v in cur:
                if not re.search(a, v):
                    nxt.add(v)
        elif kind == "xform":
            for v in cur:
                nxt.add(re.sub(a, _ref(b), v, count=1))
        elif kind == "derive":
            for v in cur:
                nxt.add(v)
                nxt.add(re.sub(a, _ref(b), v, count=1))
        cur = nxt
        if len(cur) > 32:
            break
    return cur


def main():
    if not os.path.exists(CACHE):
        sys.exit("缺少 %s，先跑 tools/gen_dict.py" % CACHE)
    sylls = load_syllables(CACHE)
    print("音节数:", len(sylls))

    lines = []
    cover = {}
    for name, rules in SCHEMES.items():
        codes = {}
        missing = []
        for s in sylls:
            # 管线里的 A~Z 只是占位符（对应 Rime 里的 ⓆⓌ 之类），最后统一转小写即真实键位
            out = {c.lower() for c in apply_rules(s, rules) if 1 <= len(c) <= 2}
            if not out:
                missing.append(s)
                continue
            for c in out:
                codes.setdefault(c, []).append(s)
        cover[name] = (len(codes), len(missing))
        for code in sorted(codes):
            lines.append("%s\t%s\t%s" % (name, code, ",".join(codes[code])))
        if missing:
            print("  %-8s 未覆盖音节 %d 个: %s" % (name, len(missing), " ".join(missing[:10])))

    header = [
        "# EtaIME 双拼码表（自动生成，勿手改）",
        "# 方案: flypy 小鹤 / zrm 自然码 / mspy 微软 / sogou 搜狗 / abc 智能ABC / ziguang 紫光",
        "# 格式: <方案><TAB><按键码><TAB><对应全拼音节，逗号分隔>",
        "# 依据各方案公开键位图生成；只存事实性映射，不含任何第三方代码",
    ]
    with open(OUT, "w", encoding="utf-8") as f:
        f.write("\n".join(header) + "\n")
        f.write("\n".join(lines) + "\n")
    for k, (c, m) in cover.items():
        print("  %-8s 码数=%d 漏=%d" % (k, c, m))
    print("wrote %s  %.1f KB  %d 行" % (OUT, os.path.getsize(OUT) / 1024.0, len(lines)))


if __name__ == "__main__":
    main()
