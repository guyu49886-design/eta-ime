# Eta 输入法

一个 **能连 Eta 的 Android 输入法**：拼音打字是本地词库，选中文字后可以直接让 Eta 里的模型帮你润色、翻译、续写、精简、改写正式语气、解释，结果一键插回输入框。

- 语言：**Kotlin**（100% Kotlin，无 Java 业务代码）
- 包名：`com.eta.ime`
- 最低版本：Android 14（API 34），targetSdk 36
- 体积：约 2.2 MB（不打包任何第三方 SDK，除模型接口外不发任何请求）
- 签名：项目维护者私钥（见「签名」一节）

![应用图标](docs/icon-preview.png)

![微信白（默认）：纯白键帽 + 6.5dp 圆角 + 0.7dp 浅影 + 微信绿](docs/screenshots/keyboard-wetype.png)

![打一个 i：候选 12 个，首候选实心胶囊；键帽底部是韵母提示](docs/screenshots/keyboard-candidates.png)

![设置页：一级大字号入口 + 底部液态玻璃 Dock](docs/screenshots/settings-home.png)

![触感与音效：时长/强度/抬起反馈，音效音量与音色，可试听](docs/screenshots/settings-feel.png)

![按键与候选：圆角、投影按 0.1dp 调，键盘高度单独一页](docs/screenshots/settings-keys.png)

![数据页：内置词库统计 / 常用语 / 备份与恢复](docs/screenshots/settings-data.png)

![内置词库统计：词条数与体积，全部本机](docs/screenshots/settings-dict.png)

![常用语：一行一条，点条目即删](docs/screenshots/settings-phrases.png)

![外观页：切 Tab 时药丸在两项之间滑动，宽度也跟着变](docs/screenshots/settings-look.png)

![主题选择：5 套配色带色点，勾选当前项](docs/screenshots/settings-theme.png)

![深灰主题：Dock 换成 #1A1E24 半透明胶囊 + 纯黑投影](docs/screenshots/settings-dark.png)

> 以上截图取自 v1.4.0 实机渲染（1200×2670 虚拟屏，微信白 / 深灰主题，小鹤双拼）。`docs/screenshots/` 里只保留当前版本外观，旧的 1.0.0–1.3.0 早期截图已删除。

---

## 1. 它做什么

| 能力 | 说明 |
| --- | --- |
| 拼音输入 | 全拼（默认）+ **六种双拼**（小鹤 / 自然码 / 微软 / 搜狗 / 智能ABC / 紫光）+ 前缀补全 + 简拼 + 用户选词记忆，词库 8.7 万条读音 / 11.9 万词条（`assets/pinyin.txt`） |
| 双拼自动分号键 | 微软 / 搜狗 / 紫光的 `ing` 在 `;` 上：中文态第二行 L 右侧自动补出 `;` 键（27 键），切英文恢复 26 键 |
| 方案切换 | 设置页「输入方案」点一下，或长按键盘左上角 `中/英` 键直接换方案 |
| 中英混输 | 空格/回车即上屏，`中/英` 键切换；英文模式直接字母上屏 |
| 符号页 | `?123` 切换数字符号，长按出二级符号（`，`→`、`，`。`→`？`…） |
| 候选栏 | Canvas 自绘胶囊候选，首候选为实心强调色胶囊（16sp），其余浅灰底描边；点击选词并把**真实全拼**写进用户词库 |
| 顶部 AI 动作条 | `润色 / 翻译 / 续写 / 精简 / 正式 / 解释`，把光标前文（或选中文本）交给 Eta 里的模型 |
| 结果回填 | 模型结果变成一排候选，点一下插回原输入框；「回到原文」可撤销 |
| 交给 Eta | `在 Eta 里继续`：把当前文本 `ACTION_SEND` 给 Eta 主界面继续处理 |
| 剪贴板 | 键盘顶栏读取最近剪贴板，一键上屏（Android 13+ 系统气泡提示由系统控制） |
| 手感 | 按键震动 / 按键音 / 键盘高度（220–340dp）/ **五套主题**（晴空蓝、清透白、暖沙、深灰、纯黑）+ 键帽投影、描边与底板渐变 |
| 双拼键位提示 | 键帽底部标出该键的韵母（如小鹤 `k`=ing、`m`=ian），与键名相同的自动不显示；仅中文 + 双拼时生效，设置里可关 |
| 崩溃日志 | 本地落盘（`files/crash/`），设置页可查看/导出，**不自动上传** |
| 更新 | 启动后静默检查 GitHub Releases，只在设置页提示；点「下载」→ 系统安装器二次确认才装 |
| 自检 | 设置页内置「键盘外观预览」「键盘自测」，无需真实输入框也能看效果 |

---

## 2. 六种双拼（v1.1.0 新增）

一个词库、一套键盘，六种主流双拼随便换。切方案只影响「按键码 → 音节」这一层，其余（候选排序、词频记忆、简拼、AI 动作条）完全共用。

| 方案 | id | `ing` 打在哪 | 键盘 |
| --- | --- | --- | --- |
| 小鹤双拼 | `flypy` | `k` | 26 键 |
| 自然码 | `zrm` | `y` | 26 键 |
| 微软双拼 | `mspy` | `;` | **27 键**（中文态补分号键） |
| 搜狗双拼 | `sogou` | `;` | **27 键** |
| 智能ABC | `abc` | `y` | 26 键 |
| 紫光双拼 | `ziguang` | `;` | **27 键** |

- **自动分号键**：`;` 只在中英状态下「中文」时补出，位置固定在第 2 行 `L` 右侧；切到英文立刻收回 26 键，英文标点不会被吃掉。
- **换方案**：设置 → 外观 → 输入方案（7 个 chip 一次点完），或长按键盘左上角的 `中/英` 键，候选条位置直接出方案列表。
- **码表来源**：只取各方案**公开键位图的事实映射**（与 iDvel/rime-ice 的 `double_pinyin*.schema.yaml` 一致），由 `tools/gen_schemes.py` 跑一遍 423 个音节生成 `assets/shuangpin.txt`（32 KB，2580 行，格式 `方案<TAB>码<TAB>音节`），**没有复制任何 GPL 代码**，本项目仍为 Apache-2.0。
- **半截输入**：只按了一个键时按首键前缀展开（例如小鹤 `v` = zh 开头全部音节），2 键成音节就精确匹配，多音节自动串起来（`n i v s` = ni + zhong）。
- **性能**：词库后台线程加载（实测 73 ms / 8.7 万键 / 11.9 万词），候选按词频轮流上屏，单键输入也不会把几十条备选全算一遍。

---

## 3. 怎么连上 Eta

输入法不是 Eta 的插件，也不在 Eta 进程里跑。它复用**同一套 provider 配置**去调用同一个兼容 OpenAI 的端点，提供三种接法（任选其一）：

### ① 从 Eta 导入（推荐，需要 root）

设置 → `① 从 Eta 导入配置`。
实现方式：`su -c cat /data/data/io.github.mangi.eta.coexist/databases/eta.db` 读一份快照到应用私有目录，再用 `SQLiteDatabase` 只读打开，取 `model_providers` / `provider_models`：

```sql
select id, type, name, base_url, api_key
from model_providers
where is_enabled = 1 and api_key != ''
order by sort_order;
```

密钥只写进本应用 `SharedPreferences`，界面上以密码框显示，日志与崩溃文件不会写出它。

### ② 侧载配置文件（免 root）

```bash
# 装机后放（com.eta.ime 的卸载会带走外部目录）
cat > /sdcard/Android/data/com.eta.ime/files/config.json <<'JSON'
{
  "base_url": "https://你的端点",
  "api_key": "sk-...",
  "model": "模型 ID",
  "provider_name": "显示用名字"
}
JSON
```

应用启动时（设置页 / 键盘服务）检测到未配置就自动读取这个文件。

### ③ 手动填写

设置页三个输入框：`Base URL`、`API Key`、`模型 ID`，点 `② 保存并测试` 会真的发一次 `ping` 请求并显示返回内容（例如「连接正常，模型回了：OK」）。

> 端点拼接规则：base 去掉尾部 `/`，若不以 `/v1` 结尾则补 `/v1`，最后加 `/chat/completions`。Anthropic / Gemini 原生协议不在本版支持范围内（Eta 里其它 `openai_compatible` provider 都能直接用）。

---

## 4. 构建

### A. Android Studio（推荐给二次开发）

```bash
git clone <你的仓库地址> eta-ime
cd eta-ime
# 需要 JDK 17+、Android SDK 34
./gradlew assembleRelease      # 需自行配置签名；不配则 assembleDebug
```

Gradle 工程里 `namespace = "com.eta.ime"`，`versionCode/versionName` 与本地脚本保持一致。

### B. 不用 Gradle 的本地脚本（本机就是这条路打出来的 APK）

`build-local.sh` 直接串 `aapt2 → javac(R.java) → kotlinc → d8 → zipalign → apksigner`，产物 1.1MB：

```bash
./build-local.sh debug     # 未签名，快速验证编译
./build-local.sh release   # 用 keystore/eta-ime.jks 签名
```

脚本里的工具路径是这台机器上现成的 arm64 工具链（`/usr/lib/android-sdk/build-tools/debian`、`/workspace/.sdk/**`），换机器时改文件顶部的 `SDK`、`BT`、`JAVA21` 三个变量即可。

**踩过的两个坑（写在这里省你时间）**：

1. Kotlin 标准库必须作为 d8 的 **program input** 一起 dex，否则装上就 `ClassNotFoundException: kotlin.jvm.internal.Intrinsics`。
2. kotlinc 2.1.0 在 JDK 25 上会 `IllegalArgumentException: 25.0.5.1`（版本号四段解析崩溃），必须用 JDK 21 跑编译。

### 词库与图标（可重新生成）

```bash
python3 tools/gen_dict.py     # jieba 词频表 + pinyin-data → assets/pinyin.txt
python3 tools/gen_schemes.py  # 六套双拼的公开键位 → assets/shuangpin.txt
python3 tools/fetch_icons.py  # google/material-design-icons → res/drawable/ic_*.xml
python3 tools/sim_cand.py l mspy   # 不开模拟器，直接在命令行看某个按键码会出什么候选
```

---

## 5. 签名

签名是**这个项目个人的私钥**，不进仓库：

```bash
bash tools/make_keystore.sh   # 生成 keystore/eta-ime.jks + 随机口令 password.txt
```

- 证书：`CN=EtaIME (personal build), OU=Personal, O=etaimelab, C=CN`，RSA 4096，有效期 100 年
- `keystore/` 已被 `.gitignore` 排除。**换机前请离线备份**，丢了它老用户就无法覆盖安装升级
- 想让别人一起发版：把 keystore 和口令交给信任的人，或用 CI 的 Secret 注入（`KEYSTORE_BASE64` / `KEYSTORE_PASSWORD`）

---

## 6. 更新策略（静默检查，绝不静默安装）

```
启动 → 后台请求 GitHub Releases API → 有新版就在设置页显示一行
     → 用户点「下载」→ 下载到 cacheDir
     → FileProvider 交给系统安装器 → 用户在系统弹窗里点「安装」
```

- 仓库地址在 `update/Updater.kt` 的 `REPO` 常量（`owner/repo`），发布时把 APK 传成 Release 资产即可
- 只认 `tag_name` 比当前 `versionName` 大的版本，比对是逐段的数字比较，`1.0.10 > 1.0.9`
- 需要 `REQUEST_INSTALL_PACKAGES`；Android 8+ 首次要走一次「允许来自此来源」
- 用户不同意就永远不装：没有 `PackageInstaller` 静默通道、没有无障碍模拟点击

---

## 7. 日志与隐私

- 不做任何统计埋点、不接第三方 SDK、没有设备指纹
- 崩溃：`Thread.setDefaultUncaughtExceptionHandler` → `files/crash/crash-<时间>.txt`，只保留最近 20 份；键盘视图构建异常也会记一份并以「只显示键盘本体」兜底
- 设置 → 诊断：列出崩溃文件、一键导出成文本、清空
- 上屏的文本只在你按下 AI 动作键时才发给你自己配置的端点；拼音和候选全在本地

---

## 8. 第三方资源与许可

| 资源 | 用途 | 许可 |
| --- | --- | --- |
| [google/material-design-icons](https://github.com/google/material-design-icons) Material Symbols | 功能键图标（`backspace / keyboard_return / keyboard_capslock / space_bar / mood / mic / translate / auto_awesome / content_paste / settings / language / keyboard_hide / undo / content_copy / more_horiz / arrow_upward`） | Apache-2.0 |
| [florisboard/florisboard](https://github.com/florisboard/florisboard) | 键宽/间距/候选胶囊圆角等尺寸体系参考（**只取数值，未拷贝代码**） | Apache-2.0 |
| [fxsjy/jieba](https://github.com/fxsjy/jieba) `dict.txt` | 词频词表 | MIT |
| [mozillazg/pinyin-data](https://github.com/mozillazg/pinyin-data) | 汉字读音 | MIT |

图标以 VectorDrawable 形式内置（`tools/fetch_icons.py` 从官方 SVG 转换，viewBox `0 -960 960 960` 需用 `<group translateY="960">` 平移进正区间）。详见 `NOTICE`。

本项目以 Apache-2.0 发布，见 `LICENSE`。

---

## 9. 已知边界

- 词库是「高频词 + 单字」的精简版，没有词性/联想；想换完整 Rime 词表，按 `pinyin.txt` 的 `拼音 词1 词2 …` 格式覆盖即可
- 简拼已做（纯声母），六种双拼已做；九宫格、手写、语音尚未实现（`PinyinEngine.candidates` 留了扩展点）
- 双拼的键位码表是按公开键位图生成的**事实映射**，个别方言读物/生僻音（如 `hng`）没有码，落到全拼兜底
- 不支持 Anthropic / Gemini 原生协议；不支持多用户/工作资料
- 虚拟显示下系统不会把输入法挂上去（`mBoundToMethod=false`），所以自动化验证走的是「键盘外观预览」页（同一套 `KeyboardView` / `Layouts` / `Palette` / `PinyinEngine`）；虚拟屏号会变（本机实测从 40 变成 41），用 `dumpsys display | grep mDisplayId` 现查再 `am start --display <id>`
## 10. 变更记录

### 1.4.0
- **动效**：Dock 药丸改成 420ms「缓入缓出 + 落位前 5% 回弹」，途中横向抻长 12%；页面切换新页淡入 + 上浮 30dp + 0.985→1 微缩放，旧页同步淡出；开关 300ms，圆钮横向拉伸 34%、纵向压扁 6%，轨道从左往右灌进绿色
- 全部动效走自驱动 `Ticker`（`Choreographer.FrameCallback`），不受系统「动画时长缩放」影响
- **修**：1.3.0 的包实际没装机（`versionCode=4`），这一版把动效真正带上设备（`versionCode=5`）
- **修**：targetSdk 36 下预测式返回会绕过 `onBackPressed`，导致二级页按 Back 直接退出；改为 `OnBackInvokedDispatcher` 注册回调，二级页 → 回 Tab0 → 退出三层恢复
- **键盘换成微信输入法风格**：底 `#F2F3F5`、纯白键帽、功能键 `#F7F8FA`、按下 `#E2E4E8`、主色微信绿 `#07C160`；键帽圆角 6.5dp（原 9.5dp）、投影 0.7dp（原 1.4dp）、描边降到近乎不可见、键名 22dp
- **按键音**：自研合成三个短音（6 / 15 / 19ms，44.1kHz 单声道，峰值 -5dBFS，低频 + 1.5ms 触点瞬态），`SoundPool` 播放，音量 0–100%、三种音色（温和 / 清脆 / 沉闷），默认开
- **震动**：时长 5–40ms、强度 10–255（`VibrationEffect` amplitude）、可选抬起补震，默认 15ms / 60
- **设置 IA 按 WeType-Tool 重排**：输入 / 外观 / 数据 / 连接；新增「触感与音效」「按键手势」「按键与候选」「内置词库」「常用语」「备份与恢复」
- **26 键下滑动作**：复制 / 粘贴 / 全选 / 撤销 / 表情 / 切中英，纵向滑出 34dp 触发，横滑仍走选词
- 备份：整份配置导出 `eta-ime-backup.json`（含主题、方案、键高、触感音效、手势、常用语），可一键恢复

### 1.3.0
- **设置页整体重做**：一级页面只留大字号入口行（21sp 标题 + 13sp 副值 + `›`），点进去才是选择器／开关／滑杆；标题区统一成「mono 小标 + 34sp 粗标题 + 34×4dp 主题色短线」
- 底部换成自绘 **GlassDock**（`SettingsActivity.GlassDock`，纯 Canvas）：浮动玻璃胶囊 + 外投影 + 顶部高光，选中项长出一枚按主题色 13% 染色的药丸，切 Tab 时药丸**中心点与宽度同时插值**（260ms `PathInterpolator`）
- Dock 图标四个全部自绘：键盘 / 对比圆 / 三根竖条 / 两个相交圆；未选中只显示图标，选中才带 13sp 标签
- 按下反馈统一成 `RippleDrawable` 水波纹 + 0.985 缩放回弹；开关改成自绘 Toggle（44×30dp，170ms 滑动）
- 修：自绘 Toggle 关态因为混合函数强制 alpha=255 变成纯黑，现按主题取灰
- 修：Dock 与系统手势条重叠，接 `WindowInsets` 后底部间距 = 14dp + 系统栏高度，内容区底部留白同步加
- 返回键分层：先退二级页面 → 再退到「输入」→ 再退出

### 1.1.0
- 新增 **六种主流双拼**：小鹤（默认）／自然码／微软／搜狗／智能ABC／紫光，共享同一套词库
- 微软／搜狗／紫光的 `ing` 落在 `;`：中文态第二行 `L` 右侧自动补出分号键（27 键），切英文恢复 26 键
- 设置页新增「输入方案」七个 chip 直接切换；长按键盘 `中/英` 键也能就地换方案
- 词库从 4.2 万读音 / 8 万词条扩到 **8.7 万读音 / 11.9 万词条**（jieba + pinyin-data，词长放宽到 5 字）
- 词库改后台线程加载，解析去掉逐行正则：实测 611 ms → **73 ms**，键盘先出、第一次取候选时不卡
- 双拼候选改为「按词频展开前 10 条全拼串轮流上屏」，单键输入与长码都不再空转；不再把裸拼音串当候选塞进候选条
- 候选加一层最近一次查询的缓存，重复渲染同一编码不再重算

### 1.0.0
- 首个可用版本：自绘键盘 + 拼音候选（全拼/简拼）、四套配色、键盘高度可调
- 连接 Eta 的模型 provider（从 `eta.db` 导入或侧载 `config.json`），润色 / 翻译 / 续写 / 精简 / 正式 五个动作
- 剪贴板历史（长按「…」）、表情面板（符号页 ☺，144 个）
- 中文态全角标点自动映射、Shift 临时打大写英文
- 静默检查更新（GitHub Releases），找到新版本只提示、不自动装
- 崩溃与打点日志写 `files/logs/`，不含输入内容

## 11. 开发文档与交接

| 文档 | 内容 |
|---|---|
| [`docs/HANDOVER.md`](docs/HANDOVER.md) | **接手先看这份**：项目背景与硬约束、本版四条需求的拆解、逐条进度与证据、代码地图、构建/装机/出图命令、验收清单、未决问题、环境坑、关键决策、五行交接卡 |
| [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) | 模块树与数据流向（按键 → 候选 → 上屏 → 学词） |
| [`docs/DESIGN.md`](docs/DESIGN.md) | 设计系统：配色、尺寸、圆角、字重、动效曲线的出处与取舍 |
| [`docs/wetype-dict.md`](docs/wetype-dict.md) | 微信输入法 `bwcn.bin` 词库格式逆向记录与候选打分重写依据 |
| `docs/release-notes-1.x.x.md` | 各版本发版说明（GitHub Release 正文来源） |

改代码前建议按 `HANDOVER.md` → `ARCHITECTURE.md` → `DESIGN.md` 的顺序读一遍：前一份讲「现在到哪了、下一步做什么」，后两份讲「为什么是这样」。
