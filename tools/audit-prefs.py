#!/usr/bin/env python3
"""静态体检：Prefs.kt 里每个属性，是否真的有「读」的地方。

判定口径：
  - 属性声明本身不计入引用；
  - 写入（`prefs.x = ...`、`x = ...` 在 Prefs 内部 setter）不算读；
  - 模块内 `prefs.<name>` 或 `.<name>` 读取才算。

输出三类：
  DEAD      只有声明，全仓零引用 —— 典型的「写了没人读」
  WRITEONLY 只有 `= value` 赋值，没有任何读取
  OK        有读取
"""
import re
import sys
from pathlib import Path

ROOT = Path('/workspace/eta-ime/app/src/main/java/com/eta/ime')
PREFS = ROOT / 'data' / 'Prefs.kt'

src = PREFS.read_text(encoding='utf-8')

# 1) 解析属性名与 sp key
props = []
for m in re.finditer(r'\n\s*(?:var|val)\s+(\w+)\s*:\s*([A-Za-z<>?, ]+?)\s*\n?\s*(?:get\(\)|$)', src):
    props.append(m.group(1))
# getter 只有一行时上面的正则抓不到，用第二遍兜底
for m in re.finditer(r'\n\s*(?:var|val)\s+(\w+)\s*:', src):
    if m.group(1) not in props:
        props.append(m.group(1))
props = sorted(set(props))

files = [p for p in ROOT.rglob('*.kt') if p != PREFS]

def usages(name):
    read, write = 0, 0
    pat_read = re.compile(r'(?<![\w.])' + re.escape(name) + r'(?!\s*=[^=])(?!\w)')
    pat_write = re.compile(r'(?<![\w.])' + re.escape(name) + r'\s*=(?!=)')
    for f in files:
        for line in f.read_text(encoding='utf-8', errors='ignore').splitlines():
            if name not in line:
                continue
            if pat_write.search(line):
                write += 1
                continue
            if pat_read.search(line):
                read += 1
    return read, write

dead, writeonly, ok = [], [], []
for p in props:
    r, w = usages(p)
    if r == 0 and w == 0:
        dead.append(p)
    elif r == 0:
        writeonly.append((p, w))
    else:
        ok.append((p, r, w))

print('属性总数:', len(props))
print('\n[DEAD] 全仓零引用:')
for p in dead:
    print('  -', p)
print('\n[WRITEONLY] 有写入无读取:')
for p, w in writeonly:
    print('  -', p, f'(写 {w} 次)')
print('\n[OK] 有读取:', len(ok))
sys.exit(0)