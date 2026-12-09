# 设计说明

配色、尺寸、图标的出处与取舍。任何一条改动前先看这里，别凭手感调。

## 1. 设计来源

键盘不是「自己发明一套皮肤」，而是把开源输入法的成熟度量搬过来，再把强调色换成国产输入法用户习惯的蓝。

| 参考对象 | 许可 | 取用内容 |
| --- | --- | --- |
| [FlorisBoard](https://github.com/florisboard/florisboard) | Apache-2.0 | 键宽 ≈33dp、键高 ≈42dp、键间距 4dp、键圆角 9dp、候选胶囊圆角 32dp、候选内边距 13dp |
| [HeliBoard](https://github.com/HeliBoard/HeliBoard)、[Trime](https://github.com/osfans/trime) | GPL-3.0 | **只看比例，没有抄代码**：一行 10 键 / 9 键缩进半键、第四行功能键分布 |
| 酷安 / MIUI / 搜狗输入法 | 闭源 | 只参考观感：冷灰底 + 纯白键、蓝色首个候选、功能键比字母键深一档 |
| [google/material-design-icons](https://github.com/google/material-design-icons) | Apache-2.0 | 全部功能键图标（Material Symbols, Outlined） |

> 快捷键：只写「尺寸体系」这件事并不侵权 —— Apache-2.0 的数值可以直接用，GPL 项目的代码不能抄，所以行结构与比例只作为观感对照。

## 2. 尺寸

| 项 | 值 | 理由 |
| --- | --- | --- |
| 键间距 | 4dp | 再大会显得松散，再小手指容易误触 |
| 键圆角 | 9dp | 与 4dp 间距配合，既不方也不「药丸」 |
| 键盘总高 | 默认 268dp（可在 220–340dp 调） | 4 行 × 67dp ≈ 常见 6.x 寸机型拇指行程 |
| 顶栏（AI 动作条） | 46dp | 与 Material 最小可点区域 48dp 接近，放得下一行 13sp 胶囊 |
| 候选胶囊 | 圆角 32dp，内边距横向 13dp / 纵向 8dp | FlorisBoard 同款比例，长词不挤压 |
| 键文字 | 20dp（长标签 12dp，功能键 12–13dp） | 单字符最大可读，双字符自动降级 |
| 9 键行缩进 | 半键宽（≈ 屏宽 / 行键数 / 2） | QWERTY 第二行视觉重心对齐 |

键盘是 **Canvas 全自绘**（`KeyboardView.kt`）：`View.onDraw` 里画圆角矩形 + 文字/图标，没有 XML 层级、没有图片资源，换肤只是换 11 个颜色值。这带来两个好处：包体小、任意分辨率不糊。

## 3. 配色

四套主题，全部按 WCAG AA（正文对比度 ≥ 4.5:1）校准：

| 主题 | 背景 | 字母键 | 功能键 | 按下 | 主文字 | 次文字 | 强调 | 强调上的文字 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 酷安冷灰（默认） | `#F0F2F5` | `#FFFFFF` | `#E6EAF0` | `#D5DCE6` | `#1A1F26` | `#667080` | `#1E6FD9` | `#FFFFFF` |
| 清透白 | `#FFFFFF` | `#F7F8FA` | `#EDF0F4` | `#DDE3EA` | `#12161C` | `#5E6875` | `#2563EB` | `#FFFFFF` |
| 深灰 | `#0F1115` | `#1A1D22` | `#14171B` | `#262B33` | `#E9EDF2` | `#98A2B3` | `#7FB0FF` | `#0A0F1A` |
| 纯黑（OLED） | `#000000` | `#17181C` | `#101114` | `#262A33` | `#F2F4F8` | `#9AA3B2` | `#7FA8FF` | `#0A0F1A` |

规则：

- **字母键比功能键亮一档**，功能键的存在感弱于字母键 —— 视线先落在字母上。
- **空格键与字母键同色**（`palette.key`），只把「Eta ␣」做小到 12dp；早期版本用功能键色，看起来像禁用键。
- **强调色只给三处**：首个候选胶囊、`AI` 图标、AI 动作条胶囊。别再加第四处。
- 深色下强调色提亮（`#7FB0FF`）而不是直接反相，避免深底上的糊边。
- 错误色 `#C62828` / 深色 `#FFB4AB`，只用于出错提示文本。

## 4. 图标

全部来自 Material Symbols（Outlined，Apache-2.0），由 `tools/fetch_icons.py` 从官方 SVG 转 VectorDrawable：

| 位置 | 图标名 |
| --- | --- |
| 退格 | `backspace` |
| 回车 | `keyboard_return` |
| 上档 | `keyboard_capslock` |
| 空格 | `space_bar`（实际用文字「Eta ␣」） |
| 表情 | `mood` |
| 语音 | `mic` |
| 翻译 | `translate` |
| AI 动作 | `auto_awesome`（着色为强调色） |
| 粘贴 | `content_paste` |
| 设置 | `settings` |
| 语言 | `language` |
| 收起键盘 | `keyboard_hide` |
| 撤销 / 复制 / 更多 / 上箭头 | `undo` / `content_copy` / `more_horiz` / `arrow_upward` |

**转换时的关键坑**：Material Symbols 的 SVG `viewBox="0 -960 960 960"`，基线在 `y=0`、字形朝负方向。直接塞进 `viewportWidth=24` 会让图形画在可视区外（表现就是「图标全空白」）。正确做法是 viewport 设 960×960，再用 `<group android:translateY="960">` 把坐标搬进正区间。`auto_awesome` 等少数素材只有 `width/height` 没有 `viewBox`，脚本里做了兜底。

## 5. 交互

| 操作 | 行为 |
| --- | --- |
| 点字母 | 中文态进 `composing` 走候选；英文态直接 `commitText` |
| 简拼 | 纯声母（`nh`、`bh`）直接命中词库，和全拼共用同一个 `PinyinEngine` |
| 中文态 Shift | 临时打一个**大写英文**，落字后自动复位 |
| 中文态标点 | 半角 `, . ? ! : ; ( ) [ ] " ' \ < > ~` 自动转全角，不区分在哪一页点的 |
| 长按字母 | 出二级符号气泡（`，`→`、`，`。`→`？`，锁在 `Layouts` 的 `popup`） |
| 长按退格 | 55ms 连发 |
| 空格 | 有候选时上屏首个候选；无候选空格 |
| 长按空格 | 弹输入法选择器（切别的输入法） |
| 长按「…」 | 打开剪贴板（当前内容 + 最近 20 条历史，前 8 条一键粘贴） |
| 表情键 | 符号页左下的 ☺，8 列 144 个表情，点一个直接上屏，点「返回键盘」收起 |
| `AI` 键 | 短按润色，**长按**打开完整动作条 |
| 点击候选 | 上屏 + `PinyinEngine.learn()` 记忆（写 `files/user_words.txt`，越常用的排越前） |
| 空输入框 | 右键读剪贴板，一键粘贴 |

安全相关：密码框（`TYPE_TEXT_VARIATION_PASSWORD`）里**禁用全部 AI 动作**，也不做候选上屏改写；键盘不申请网络以外的任何权限，不读通讯录/短信。

## 6. 候选排序

`PinyinEngine.candidates()` 三段拼接，避免「前缀词把同音字挤掉」：

1. 精确拼音的前 6 个单字（词库按词频写入，顺序即词频）
2. 前缀补全：`keyOrder` 保持写入顺序（≈ 该拼音最好词的词频），每个键取第一个词
3. 精确拼音剩下的字

例：`ni` → `你 泥 尼 拟 逆 暱 | 你们 您 …`。早期版本用 `HashMap` 迭代，前缀结果随机，`n` 会冒出「男高音」「内务部」，改成 `LinkedHashMap` + 三段式后正常。

## 7. 主题与设置页

设置页是纯代码构建的卡片流（`SettingsActivity.kt`，无 layout XML）：外层 `#F0F2F5`，卡片纯白、20dp 圆角、1dp 极淡描边，标题 13sp 次色、正文 13sp 主色，按钮为强调色文字 + 浅底胶囊。

- 切主题立即 `recreate()`，不需要重启输入法
- API Key 用 `PasswordTransformationMethod` 打码；注意**必须先 `setSingleLine()` 再设 transformation**，否则会被重置成明文（踩过）
- 键盘高度用 `SeekBar` 220–340dp，标签实时刷新（`tag = "heightLabel"` 定位）