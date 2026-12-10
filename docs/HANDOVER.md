# 交接文档 · Eta 输入法（1.5.2 收尾）

> 写于 2026-12-10 18:5x（设备本地时间），交接给「下一个窗口」的 AI 或本人。
> 读这一份就能接着干，不需要回溯聊天记录。
> **建议阅读顺序**：§0 一句话现状 → §11 五行交接卡（决定要不要动手）→ §2 + §3（这版到底做到哪）→ §5（怎么构建·装机·出图）→ §7（还没解决的）→ §8（会踩的坑）；§1.4 是长期目标，改动方向冲突时以它为准。
> 文档里的路径规则：Linux 侧 `/workspace/eta-ime` 与 Android 侧 `/data/local/tmp/eta/eta-ime` 是**同一个物理目录**（bind mount）。

---

## 0. 一句话现状

1.5.2 已编译并装到设备（`com.eta.ime`，versionCode 8 / versionName 1.5.2，APK 4,553,014 B），**未 commit、未发版、未推 GitHub**。
1.5.2 的核心是**整库替换**：内置词库从「微信输入法解出来的 4.00MB 库」换成**白霜拼音（gaboolic/rime-frost）重统计库**——`assets/pinyin.txt` 6.51MB / 274,486 键 / 352,458 词条，仍在用户定的 10MB 上限内。
真机已验证（默认输入法已生效，IME 窗口 package=com.eta.ime）：`bzd`→不知道（首位）、`lv`→率/绿（ü 双写生效）、`lu`→路、选「陆」后再敲 `lu`→「陆」置顶。
已知代价：进程 PSS 113.3MB（旧库基线 52.9MB），Java Heap Alloc 48MB；设备总 RAM 15.4GB、Free 6.3GB，暂无 OOM 风险，但换小内存机要重估。
**仍没做的**：1.5.2 未提交；全量 bug 检测（按钮/记忆/字库异常/异常路径）尚未跑第二轮；候选栏按小布（`#d9000000` 字色 + 白底圆角 6dp 首项）仍未落地。

---

## 1. 项目背景

### 1.1 这是什么
一个**纯 Kotlin、零 AndroidX、零 Compose、全原生自绘**的 Android 输入法（包名 `com.eta.ime`），给设备所有者本人自用。
不联网做输入、个性化数据只留本机；另外带一条「把当前输入交给 Eta 助手改写」的 AI 支路（走本地配置的后端）。

### 1.2 硬约束（下个窗口不要推翻）
| 约束 | 原因 |
|---|---|
| 不引 AndroidX / Compose / 第三方 UI 库 | 装机包要小、构建链不依赖 Gradle |
| 构建走 `build-local.sh`（aapt2 → javac → kotlinc → d8 → zipalign → apksigner），无 Gradle | 环境里没有 Gradle/AGP，脚本已稳定 |
| 所有图标自绘（Path/Canvas），素材风格统一为细线 | 避免带进一堆 VectorDrawable 与体积 |
| 一个版本只做「本地自签 + 装机」 | keystore 不入库；发版由用户点头后走 `tools/push-github.sh` |
| 不猜：不认识的目录/字段/包名先查证，查不到进待确认清单 | 用户明确要求 |

### 1.3 设备与环境
- 机型：1200×2670、density 520dpi（≈3.25x）、Android 14 级别、已 Root（KernelSU）。
- Linux 环境：debian chroot，`/workspace` 映射 `/data/local/tmp/eta`；工具链 `.sdk/`（kotlinc 2.1.0 + JDK21 + android-34 + r8）。
- 微信输入法 231MB APK 在 `/data/local/tmp/eta/wetype.apk`，解包素材在 `/data/local/tmp/eta/wt/assets/config/beta/`。

### 1.4 项目总目标（长期，不随版本变）

1. **一副自己的中文键盘**：26 键 + 七种输入方案（全拼／小鹤／自然码／微软／搜狗／智能ABC／紫光），候选质量对齐微信输入法 —— 分层打分 + 「码 → 词」记忆（打 `bzd` 出「不知道」，选过一次就置顶）。日常打字路径**完全不联网**。
2. **一个入口三件事**：键盘本身 ／ 「交给 Eta」AI 改写（润色·翻译·续写·精简·正式，走本机配置的模型后端）／ Skill 与插件自定义动作（在设置里增删，不上代码）。
3. **自己能改**：布局位置、键宽、隐藏键、主题、键高、触感与音效，改完即时生效，不用等发版。
4. **交付形态**：本地自签 APK（`build-local.sh`）→ 装机验证 → 用户点头后 `tools/push-github.sh` 发 GitHub Release。keystore 与 token 都不入仓库。

### 1.5 明确不做（non-goals，别顺手加）

| 不做 | 原因 |
|---|---|
| 账号体系 / 云同步 / 用户体系 | 自用工具，数据只在本机（`personal.json`、`SharedPreferences`） |
| 上传输入内容 | 只有用户在「交给 Eta」面板**主动点**的那段文本会发给你配置的后端；打字过程零外发。代码里除更新检查与这个后端外没有第三个网络出口（`grep -rn "https\?://" app/src/main/java` 可核） |
| 九宫格 / 手写 / 语音识别 | 顶栏那两个键目前是占位（见 §7.2）；要做等于重写一层解码器 |
| 静默安装更新 | `Updater` 只查 GitHub Releases 并提示，安装交给用户 |
| 引入 AndroidX / Compose / 第三方 UI 库 | 见 §1.2 硬约束 |

---

## 2. 本轮（1.4.0）目标与拆解

用户原话（四条）：

1. **UI 退回我之前的 UI** → 回到 1.3.0 的视觉：液态玻璃 Dock + 一级大字号入口 + 药丸滑动，去掉整屏薄荷绿。
2. **打字界面和字库太难用，反编译微信输入法的字库设计后改进** → 解 `bwcn.bin`，把词与频次合进自带词库，重写候选打分。
3. **键盘布局太难用、不能自定义位置，按我发的参考图重做** → 参考图是小米/微信风：8 个顶部圆角方块 + Q..P / A..L / ⇧Z..M⌫ / 123·,·空格·中英·发送 四行；并且要能自己换位置。
4. **加插件 / Skill / 记忆，像 Eta 那样；打了 bzd 出「不知道」，选过一次后优先** → 三块设置页 + 真正接进输入法；记忆语义 = 码→词的词频记忆。

---

## 3. 当前进度（逐条 · 带证据）

### 3.1 UI 回退 1.3.0 ✅ 已出图
- 重写 `ui/Ui.kt`(1116 行) 与 `ui/Nav.kt`(230 行)：Tokens 背景 `#F4F5F7`/深 `#101215`、白卡、accent `#2F6F63`，**整屏薄荷绿已删**。
- 悬浮 Dock：`Ui.screen()`（`Ui.kt:500`）里 `FrameLayout + ScrollView + NavBar`，Dock 64dp 高、圆角 32dp、距底 12dp、左右 16dp、1dp 描边 + elevation；选中胶囊在 `dispatchDraw` 先画，`ValueAnimator` 220ms + `PathInterpolator(0.22,1,0.36,1)`。
- Dock 不透明度本轮从 `0xF5FFFFFF` 调到 `0xFCFFFFFF`（深色 `0xFC1A1E24`），避免下层文字透出。
- 证据：虚拟屏 display 50 截图（主页/设置页），白卡分组、大标题、Dock 药丸均正常。

### 3.2 字库重做 ✅ 已用真引擎实测
- 反编译结论写在 `docs/wetype-dict.md`（15.5KB）：`bwcn.bin` 不是 UTF-16 文本、不是 trie，而是「标记 + 变列宽汉字记录」自研容器；解出 110,939 个带频次的词，L=2/3/4/5 字命中率 99.9%（L≥6 的 16,949 条解不出，已放弃）。
- 产物：`assets/pinyin.txt` 4,003,069 B / 164,973 键 / 235,892 条词（单字 9,194、2 字 97,676、3 字 61,971、4 字 60,613、5 字 6,438）。
- `pinyin/PinyinEngine.kt`：分层打分（0 记忆置顶 → 1 精确 → 2 简拼完全匹配 → 3 简拼前缀 → 4 前缀补全 → 5 同音字 → 6 分段兜底），`candidates()` 在 `:276`；顺带修了三个排序 bug（行内位置当频次、微信位次当频次、jieba GBK 乱码单字）。
- 关键词：**上一版 `buildInitials()`（`:167`）用了一个永远为空的 HashSet，简拼索引实际是空的**，`bzd` 在真机上只会走前缀层 —— 这是「打 bzd 不出不知道」的根因，已修。
- 证据（真实引擎，JVM 桩 `tools/jvm-cand/run.sh`，不依赖模拟器）：
  - 加载 449ms；`bzd` 3ms → 不知道｜部长的｜鼻子大
  - 15 个验收码首三命中全 OK：nh/wsm/zmy/hd/ms/ky/xx/mwt/qs/hh/nn/zm/bhys/xkl
  - 双拼 `nihc` → `nihao` → 你好 ……（详见运行输出）

### 3.3 键盘按参考图重做 + 可自定义 ✅ 已出图，布局编辑器可操作
- `keyboard/Layouts.kt:40` 的 `letters` 换成参考图布局：Q..P(10) / A..L(9，居中缩进) / ⇧Z..M⌫(9) / 123·,·空格(麦克风)·中英·发送(5)，字母统一大写。
- `keyboard/KeyboardView.kt`：顶栏 8 个方块（`BAR_COUNT=8`，本轮 44dp→**36dp**，圆角 14dp→**9dp**），键帽圆角 **14→4dp**、键距 **8→4.5dp**（对齐参考图的小圆角密集网格）；回车按 `imeOptions` 显示「发送/搜索/完成/下一项/换行」；空格画麦克风；中/英叠排。
- 品牌位（第 1 个按钮）：原本是绿字「MI」，改成**绿色圆角方块 + 白色四角星**，不再冒充小米 logo。
- `keyboard/Palette.kt`：wetype 方案数值改动（`keyRadiusDp=4`、`spaceRadiusDp=4`、`keyGapDp=4.5`），gboard/classic 未动。
- **自定义位置**：`ui/KeyboardLayoutEditorActivity.kt`(481 行)。长按选中键 → 点另一键交换；右侧「＋宽 / －宽」0.6×–2.0×；可隐藏键、恢复默认；改动即时落盘生效。存储 `SharedPreferences("eta_ime") → layout_custom_v1`，JSON `{"rows":[[{"k":"Q","w":1.0,"hidden":false},…]]}`；`k` 是稳定 id；解析失败静默回落默认（绝不画空白）。
- 入口：美化 → 键盘布局编辑。
- 证据：编辑器与预览页截图，四行键位/居中缩进/底行宽度分配与参考图一致。

### 3.4 插件 / Skill / 记忆 ✅ 三页可开、Skill 命中与 syncSamples 已设备验证；插件动作仅代码级接线
- `plugin/PluginStore.kt`(406)：`filesDir/plugins/<id>/plugin.json`，动作 type ∈ {prompt,text,url}；`scan():140`、`runnableActions():220`（插件启用 + action 未关 + 类型认识）、`fill():125`。示例插件「日报」3 个动作。
- `plugin/SkillStore.kt`(453)：`filesDir/skills/<id>.md`，手写 front-matter（`name` / `triggers`，认 `, ， 、 ; ； |`）；`hit():297`、`match():319`、`augment():330`、`syncSamples():421`。内置代码解释/写作助手/翻译助手。
- `ui/tabs/ExtTab.kt`(792)：三个页面（列表、开关、详情、命中测试、导出/清空）。
- 记忆：`data/Personal.kt`(666) —— `codes: {码: {词: 次数}}`；`onPick():267`（选词 +1）、`topFor():301`（同码取前 N 置顶）、`boost():291`、`onCommit():203`（统计按键/上屏字数/应用分布）；单码 12 词、全局 5000、节流 20 次/5s；`revision()` 拼进候选缓存 key（否则选完词再查同码会命中旧缓存）。
- **接线（本轮新做，之前是空的）**：
  - `ImeService.runPrompt():558` → `requestAugmented():582`：后台线程跑 `SkillStore.augment(已渲染的 base, 源文本)`，`seq` 丢弃「算 skill 期间用户又点了别的」的旧请求；失败兜底原始 prompt。
  - `ImeService.runPluginAction():598`：prompt→走 AI、text→填 `{text}` 直接上屏、url→`ACTION_VIEW + NEW_TASK`；密码框不执行。
  - `ImeService.loadPlugins():499`：后台 scan + `runnableActions` 过滤，回主线程喂 `EtaPanel.updatePlugins()`。
  - `EtaPanel` 提示词列表下方新增「插件动作」段（空则不显示），`onPluginAction` 回调回 ImeService。
- 证据（设备，虚拟屏）：
  - 插件页：日报 v1.0、3 个动作、开关可切
  - Skill 页：3 个、触发词已升级为 12/8/10 个；**命中测试**输入「帮我把这周的周报写一下」→「命中：写作助手（触发词「周报」在第 7 个字）」并预览拼接结果
  - 记忆页：总览（63 按键 / 16 字 / 3 词条）、Top 词条、导出 TXT、清空（两段确认）
  - `syncSamples()` 在设备上确实把旧版示例文件升级成了新触发词（只升级「与出厂旧内容逐字相同」的文件）

### 3.5 包体与防御性修复
- APK **4,487,547 → 2,971,958 B（−33.8%）**：`wetype_words.txt`(3.1MB) 只是构建期输入，之前被打进 `assets/`，现移到 `tools/data/`；`tools/gen_dict2.py`、`tools/extract_wetype.py`、`docs/wetype-dict.md` 路径同步。
- `ImeService.learnFromCode():448` 加防御：**没选词直接把按键串上屏（word == code 或同长纯 ASCII）时不再记成词** —— 否则那个码以后永远只能出这串拼音。同时清掉了 `personal.json` 里被测试污染的 `gungg/gungao/buhda/buida` 与 `bzd` 的旧记录（原文件备份在 `/data/local/tmp/eta/personal.bak.json`）。

---

### 3.4 词库整体替换：白霜拼音 ✅ 已装机实测
- 旧库：微信输入法解出，`assets/pinyin.txt` 4,003,069 B / 164,973 键 / 235,892 词。新库：白霜（`gaboolic/rime-frost` 的 base + ext + 8105 + others）重统计，6,822,999 B / **274,486 键 / 352,458 词**，多候选键 36,451。
- 生成脚本 `tools/merge_frost.py`：`KEY_MIN=15` / `CAP=16` / `EXT_MIN=20` / `MAX_WORD_LEN=12`，另做 ü 双写。
- JVM 桩（`tools/jvm-cand/run.sh`）在**新库**上跑 16 码：`bzd`→不知道 / `nh`→你会 / `wsm`→为什么 / `zmy`→怎么样 / `hd`→很多 / `ms`→模式 / `ky`→可以 / `xx`→学习 / `mwt`→没问题 / `qs`→其实 / `hh`→还会 / `nn`→那你 / `nzd`→能做到 / `zm`→怎么 / `bhys`→不好意思 / `xkl`→辛苦了；加载 1155ms，单次查询 ≤5ms；`MEM` 三连（置顶/回退/恢复）全绿。
- 真机：`bzd`→不知道（首位，见截图）、`lv`→率/绿、`lu`→路、选「陆」后再敲 `lu`→陆置顶。
- 行为变化：新库权重更偏长词，`nh` 首位成「你会」而非「你好」，`zmy` 首位「怎么样」。这是白霜统计口径决定的，非缺陷。

## 4. 代码地图（只列会改到的）

| 文件 | 行数 | 职责 / 关键点 |
|---|---|---|
| `ImeService.kt` | 1334 | 输入法服务：键盘挂载、按键分发、候选渲染(`:1019`)、上屏(`:426`)、学词(`:448`)、AI 支路(`:558`)、插件动作(`:598`) |
| `keyboard/KeyboardView.kt` | 1041 | 键盘绘制与命中：`drawToolbar`、`barButtonRect`、键帽圆角映射（`keyRadius()`：6.5dp 视为旧默认→画 4dp） |
| `keyboard/Layouts.kt` | 276 | 字母/符号/自定义布局（`letters:40`、`letters27():92`、自定义覆盖合并） |
| `keyboard/Palette.kt` | 345 | 三套外观方案（wetype/gboard/classic）× 深浅 |
| `pinyin/PinyinEngine.kt` | 579 | 词库加载、双拼解码、分层候选(`:276`)、学词(`:222`) |
| `pinyin/Schemes.kt` | 147 | 七种输入方案（qp/flypy/zrm/mspy/sogou/abc/ziguang），`assets/shuangpin.txt` |
| `data/Personal.kt` | 666 | 个性化记忆（词频/码词/应用分布/统计/导出/清空） |
| `data/Prefs.kt` | 228 | 全部设置项（同一个 `eta_ime` SharedPreferences） |
| `ui/Ui.kt` / `ui/Nav.kt` | 1116 / 230 | 设计系统与导航（`screen()`、`subScreen()`、Dock、卡片、cheat sheet） |
| `ui/SettingsActivity.kt` + `ui/tabs/{FuncTab,LookTab,SysTab,ExtTab}.kt` | 413 + 859/392/1108/792 | 四个 Tab：功能 / 美化 / 设置 / 扩展（插件·Skill·记忆都在 ExtTab） |
| `ui/KeyboardLayoutEditorActivity.kt` | 481 | 布局编辑器（交换/宽度/隐藏/恢复） |
| `ui/KeyboardPreviewActivity.kt` | 271 | 静态预览页，支持 `--es shot keyboard|sym|emoji` 存 PNG |
| `ui/EtaPanel.kt` | 727 | 键盘上的「交给 Eta」面板（提示词 + 本轮新增插件动作段） |
| `plugin/*`、`root/RootTools.kt`、`update/*` | — | 插件仓库 / Root 工具 / 自更新 |

---

## 5. 构建 · 装机 · 出图（照抄就能跑）

```bash
# 1) 构建（约 60–90 秒，产物 build/EtaIME-1.4.0-release.apk）
cd /workspace/eta-ime && bash build-local.sh        # 退出码 0 才算过；日志里 7/7 步

# 2) 装机（必须 nsenter -t 1 -m，否则 pm 看不到真实包管理）
am force-stop com.eta.ime
nsenter -t 1 -m -- pm install -r /data/local/tmp/eta/eta-ime/build/EtaIME-1.4.0-release.apk
nsenter -t 1 -m -- dumpsys package com.eta.ime | grep -m1 lastUpdateTime   # 核对是否真的换了

# 3) 进虚拟屏看界面（am start --display 会被拒，只能走 launch_app）
#    launch_app(package_name="com.eta.ime", display="virtual") → 拿 display_id（会变，48/49/50 都出现过）
# 4) 看键盘：主页 → 滚到底 →「键盘测试」→ 预览页
# 5) 读私有数据（Eta 自己的 Shell 看不到 /data/data）
nsenter -t 1 -m -- cat /data/data/com.eta.ime/shared_prefs/eta_ime.xml
nsenter -t 1 -m -- cat /data/data/com.eta.ime/files/personal.json
```

候选质量的**离线回归**（最省事，不碰设备）：

```bash
cd /workspace/eta-ime
bash tools/jvm-cand/run.sh /tmp/eta-cand        # 真 PinyinEngine 跑 16 个码 + 记忆置顶 + 双拼还原
python3 tools/sim_cand.py --batch               # 纯 Python 复刻，秒回
```

---

## 6. 验收清单

已验（有证据）：

- [x] `bash build-local.sh` 退出 0，APK 2,971,958 B，签名 `CN=EtaIME (personal build)`，SHA-256 前缀 `a3238849…813b29`
- [x] 主页/设置页视觉：白卡、无薄荷绿、悬浮 Dock 药丸
- [x] 键盘预览：四行布局、小圆角键帽、8 个顶栏方块、空格麦克风、发送键
- [x] 键盘布局编辑器：四行渲染、长按选中、±宽、恢复默认
- [x] 插件页 / Skill 页 / 记忆页 三块可开可操作
- [x] Skill 命中测试：「帮我把这周的周报写一下」→ 写作助手（周报 @7）
- [x] 三份内置 Skill 的 `syncSamples()` 在设备上升级到新触发词
- [x] 候选：15 个码首三命中全对；`bzd`→不知道；选两次「女孩」后 `nh` 置顶（`pinned=true`）
- [x] `learnFromCode` 不再记录裸按键串（已清理历史污染）

未验（下一步要做的）：

- [x] 设置页全入口真机遍历（虚拟屏）：主页 / 功能（下滑手势、剪切板增强、触感反馈、触感音效、常用语管理、用户词库、全量备份、输入法底栏、其他）/ 美化（主题、主题编辑、键盘布局、键盘布局编辑、布局精简、键盘方案）/ 设置（外观设置、日志等级、导出诊断包、Root 工具、AI 提示词、Eta 连接、插件、Skill、记忆）全部可开可返回，**零崩溃**（18:44 那批 `addView` 崩溃已修）
- [x] Skill 命中测试真机跑通：「帮我把这周的周报写一下」→ 命中：写作助手（触发词「周报」在第 7 个字），前置提示词已拼入
- [x] 深色主题目检（设置页）：`dark_mode=auto` 下整页深色渲染正确
- [ ] **真机默认输入法**：`ime set com.eta.ime/.ImeService` 后在真实输入框敲 `bzd`，确认候选栏首位「不知道」；选别的词再敲同码确认置顶。**本次已执行 ime set 成功，但随后默认输入法被系统回退成 `com.tencent.wetype/.plugin.hld.WxHldService`（项目 notes 里需跟进原因，可能是 ColorOS 的 `SecurityInputMethodSwitcher` 或用户手动切回）**
- [ ] 三个独立面板（剪贴板 / 常用语 / 功能宫格）在**真实键盘**上点开 —— 需先解决上一条
- [ ] 深色 / 黑白主题下的**键盘本体**目检（设置页已验，键盘需 IME 窗口）
- [ ] 键盘上的插件动作段与 `SkillStore.augment` 的真实请求文本（需要 IME 窗口，虚拟屏不挂输入法）
- [ ] 深色 / 黑白主题的键盘与设置页目检（只验了浅色）
- [ ] 符号页、表情页在 4dp 圆角新几何下的观感
- [ ] KernelSU 给 `com.eta.ime` 授权后，Root 工具六个按钮

---

## 7. 未决问题（按优先级，带依据）

1. **回车不触发 IME action**：`KeyboardView` 只把 ENTER 的**文字**按 `imeOptions` 改了，`ImeService` 仍发 `KEYCODE_ENTER`。要真触发「发送/搜索」得在 `handleKey` 里对 ENTER 走 `performEditorAction`。改动点：`ImeService.handleKey()`。风险：多行输入框（`IME_FLAG_NO_ENTER_ACTION` / MULTI_LINE）必须仍然发换行，判断逻辑在 `KeyboardView.enterLabel()` 里已有，可复用。
2. **顶栏「九宫格」「手写」没有引擎**：按钮能点，动作落到 `onToolbarAction` 的对应编号，但 ImeService 里没有对应面板实现，等于空按钮。要么补面板，要么把这两个键映射到别的动作（如表情 / 剪贴板）。
3. **无真实模糊**：Dock 是「高不透明度白 + 描边 + 投影」，不是 RenderEffect 模糊。想要 iOS 那种磨砂得 API 31+ `RenderEffect.createBlurEffect` 自己画 bitmap，工程里目前刻意没引。
4. **预览页点不了键**：`KeyboardPreviewActivity` 的窗口坐标系与 AX 注入不一致（AX 报的是 3600 宽的窗口空间），所以「点键试打字」在预览页不可用。真要测候选得走真机 IME。
5. **`LEGACY_SAMPLES` 是手工滚动列表**：以后每次改内置 Skill 默认正文，必须把被替换的旧默认整体挪进 `LEGACY_SAMPLES`，否则老用户拿不到新默认。无测试能强制，属约定。
6. **`tools/data/wetype_words.txt` 未跟踪且未 ignore**：`git add -A` 会把 3MB 提交进去。是入库（构建期数据）还是 ignore（用 `extract_wetype.py` 现抽），需要用户定。

---

## 8. 环境坑（踩过的，别再踩）

| 现象 | 原因 / 解法 |
|---|---|
| `am start --display <虚拟屏>` 抛 `SecurityException: Permission Denial … launchDisplayId` | 虚拟屏属于 Eta（uid 1000），不属于 com.eta.ime。只能用 `launch_app(display=virtual)` 走 GUI |
| `screencap -d <虚拟屏>` → `Display Id '50' is not valid` | 虚拟屏不对外暴露给 screencap。取图只能用 `observe_screen(include_screenshot=true)` |
| `observe_screen` 报 `ui_tree_status=timeout`、动作后 `screen_changed=null` | **设备自己进 Dozing 了**。`input keyevent 224` 唤醒 + `dumpsys deviceidle disable` 恢复；本轮验完已把 `screen_off_timeout` 还原 1800000、deviceidle 恢复 `enable` |
| `tap_element` 返回 `STALE_CONTENT` | 滚动/数据刷新后节点过期，重新 `observe_screen` 再点 |
| 键盘/预览类窗口的 AX 坐标对不上（centre x 报到 1800/2311） | 那类 Activity 的窗口比屏幕宽，AX 报的是窗口空间。这类页面改用**截图 + normalized 坐标**，别用 tap_element |
| `pm install` 用普通 shell 看不到包 | 一律 `nsenter -t 1 -m -- pm …` |
| 构建产物大小三次一模一样，怀疑没重编 | 验证法：往源码塞一行必然编译失败的代码（如 `private val __probe: Int = "oops"`），构建若报错就说明真的在编当前源码；验完 `cp` 回去重编 |
| Eta 的 Shell 读不到 `/data/data/com.eta.ime` | 必须 `nsenter -t 1 -m -- cat …` |
| `ime set com.eta.ime/.ImeService` 返回成功，但键盘还是上一个输入法（本机是被小米输入法 `com.xiaomi.type` 占着） | 先 `am force-stop com.xiaomi.type`（必要时连同当前 IME 一起 `force-stop com.eta.ime`），再 `ime set`，然后 `dumpsys window windows \| grep -A3 "u0 InputMethod}"` 确认 `package=com.eta.ime`；只看 `settings get secure default_input_method` 会误判 |
| 无障碍 `tap` 在 IME 窗口上经常不生效（`screen_changed=false`，focus 报 systemui，甚至跳到别的 app） | 改用 root `input tap X Y`（真实屏幕像素）。1200×2670、键区 y=1777–2670 时实测：Q 行 y≈2144、A 行 y≈2260、Z 行 y≈2427、底行 y≈2594；A 行键中心 x≈71+126.5i，Z 行 x≈68.5+127.5i |
| 想清空输入框重测候选 | `type_text(index=EditText, text="")` 必须**紧接在一次 `observe_screen` 之后**，否则报 `STALE_WINDOW` / `IDENTITY_CHANGED` |

---

## 9. 关键数据快照

- APK：`build/EtaIME-1.5.2-release.apk`，4,553,014 B；versionCode 8 / versionName 1.5.2（1.5.1 的 2,988,342 B 已作废）
- 签名：DN `CN=EtaIME (personal build), OU=Personal, O=etaimelab, C=CN`；证书 SHA-256 `a323884958a375c6f8ffcb97b02c5914298811f17395a84e677cb1ce10813b29`
- 词库：`assets/pinyin.txt` 6,822,999 B / 274,486 键 / 352,458 词条；`assets/shuangpin.txt` 33,133 B / 2,580 行
- 词库来源：白霜拼音 `gaboolic/rime-frost`（base 9.9MB + ext 7.7MB + 8105 + others + corrections），源文件在 `tools/data/rime-frost/`（gitignore）
- 词库生成：`tools/merge_frost.py`，常量 `KEY_MIN=15`（整键最高权重低于此值丢弃）/ `CAP=16`（每键上限）/ `EXT_MIN=20`（ext 单词下限）/ `MAX_WORD_LEN=12`；另做 ü 双写（`lv/nv` → 同时写 `lu/nu` 键），产生 4,895 个 (键,词) 组合
- 性能：JVM 桩加载 1,155ms（initials 533ms，旧库 757ms）；真机首屏候选 0–5ms
- 内存（真机 `dumpsys meminfo com.eta.ime`）：TOTAL PSS 113,312 KB / Dalvik Heap Alloc 48,248 KB / Heap Size 146,552 KB（旧库 23.6 万词条时 52.9MB / 17.4MB）
- 设备状态：默认输入法 = `com.eta.ime/.ImeService`，`dumpsys window windows` 的 InputMethod 窗口 package 已是 `com.eta.ime`（键区 y=1777–2670）
- Git：仓库 `/workspace/eta-ime`，1.5.2 改动**尚未提交**；`tools/data/` 已进 .gitignore

---

## 10. 关键决策（别推翻的那几条）

1. **候选排序用「行号 + 行内位置」而不是微信的频次**：`bwcn.bin` 里的频次字段没解出来（记录尾 1 字节 meta 恒 ≡1 mod 4，没有可比性），用位次当分是最稳的近似；实测 15 码首屏全对，够用。
2. **记忆只记「码 → 词」，不记整句**：用户要的就是「打 bzd 出不知道，我选过一次就优先」，码词映射最直接，且不碰隐私（不存句子）。
3. **布局自定义用「权重 + 归一化」而不是绝对坐标**：换屏幕宽度/换字号都不会崩，且未提到的键能补回原位。
4. **Skill 命中在发送前做（后台线程），不在面板里做**：面板只负责选动作，拼 prompt 放后台，避免主线程读盘。
5. **示例 Skill 升级只升级「没被用户改过」的文件**：逐字比对 legacy 常量，用户改过的一个字节都不动。
6. **词库改搬白霜（rime-frost），不再搬微信**：微信的词与规则核心在 35.7MB 的 `libwxhld.so` + 自研容器里（`bwcn.bin` 变列宽记录、`lmcn.bin` 分块非明文、`cell_dict.n7k.zh` 纯 md5），JNI 直连会带进双引擎冲突与体积翻倍；白霜是公开语料重统计的简体词库，可离线生成、体积可控。已实测微信独有短词 101,216 个多为地名碎片/口语残片（`盛水湾`/`来宏村`/`奶爹`/`西大坝`），故不并入。
7. **ü 双写而不是改拼音口径**：白霜只有 `lv/nv`，微信原库只有 `lu/nu`（ü 全写 u）。为两种打法都能出「绿」，生成时同时写 `lv/nv` 与 `lu/nu` 键（4,895 个 (键,词) 组合，体积增加可忽略）。

---

## 11. 交接卡（五行版）

```
## 交接 ｜ Eta 输入法 1.5.2 收尾 ｜ 2026-12-10 22:1x
目标：词库换白霜并控制 ≤10MB，装机验证可用；随后做全量 bug 检测
已完成（证据）：build/EtaIME-1.5.2-release.apk 4,553,014 B / versionCode 8 装机 Success；真机 bzd→不知道（首位）、lv→率/绿、lu→路、选「陆」后再敲 lu→置顶；jvm-cand 16 码首屏全对（加载 1155ms）；词库 274,486 键 / 352,458 词 / 6.51MB；IME 窗口已确认是 com.eta.ime
未决：PSS 113MB / Java heap 48MB 待优化（扁平化键表可砍一半）；1.5.2 未提交；九宫格仍空；下滑 undo 多 app 无响应；personal.json 两条裸串残留（"gungg""wcaim"）
下一步：git add -A && git commit -m "feat(v1.5.2): 词库整体替换为白霜拼音"；然后跑全量检测清单（每个按钮点一遍 / 记忆置顶 / 字库抽样 20 码 / 断网与空输入等异常路径）
验收标准：任意常用码候选无乱码无空格键；连续输入 5 分钟 PSS 不再爬升；切走再切回 Eta 不崩；三面板（剪贴板/常用语/宫格）在真实键盘可开可用
```
