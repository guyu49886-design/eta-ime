# 架构

一棵树看懂数据怎么流。

```
com.eta.ime
├─ EtaImeApp.kt              Application：装 CrashLogger（一行）
├─ ImeService.kt             InputMethodService：键盘生命周期 + 全部会话状态
│  ├─ onCreateInputView()    顶栏(46dp) + KeyboardView(N dp)；异常时兜底只画键盘
│  ├─ onStartInputView()     判语言子类型、密码框清空 AI 上下文、同步主题
│  ├─ handleKey()            所有按键分流（AI / SHIFT / LANG / SYM / BACKSPACE / ENTER / SPACE / CHAR）
│  ├─ typeChar()             中文态入 composing 走候选，英文态直接 commitText
│  ├─ runAction()/request()  取光标前文 → AiAction 组 prompt → 后台线程调 EtaClient
│  └─ showResult()           结果变成候选排，点选插回；保留「回到原文」
├─ data/Prefs.kt             SharedPreferences 全量设置（含 memoryText、键盘高度、主题…）
├─ keyboard/
│  ├─ Palette.kt             4 套主题（COOL/LIGHT/DARK/BLACK）+ Themes.byId()
│  ├─ Layouts.kt             字母页 / 符号页：Key(label,type,weight,icon,popup)
│  └─ KeyboardView.kt        Canvas 自绘：圆角键、长按气泡、退格连发、9 键行缩进
├─ pinyin/PinyinEngine.kt    词库加载 + 三段式候选 + 用户词记忆（files/user_words.txt）
├─ ai/
│  ├─ AiAction.kt            6 个动作 + prompt 模板 + systemPrompt(prefs)
│  └─ EtaClient.kt           读 Eta DB（su）/ 侧载 JSON / chat() / ping()
├─ update/
│  ├─ Updater.kt             GitHub Releases 检查 + 下载 + FileProvider 安装
│  └─ ApkProvider.kt         零依赖 ContentProvider（openFile → 安装器）
├─ crash/CrashLogger.kt      崩溃落盘（20 份上限）+ log() 非致命记录 + versionName()
└─ ui/
   ├─ SettingsActivity.kt    卡片式设置页（纯代码构建，无 layout XML）
   ├─ KeyboardPreviewActivity.kt  外观预览（同一套 KeyboardView，可出 PNG 截图）
   └─ KeyboardTestActivity.kt     键盘自测输入框
```

## 关键数据流

**打字**

```
按键 → handleKey → typeChar → composing 累积拼音
     → PinyinEngine.candidates() → 候选条 → 点击 commitText + learn()
```

**AI 动作**

```
AI 键/胶囊 → runAction → 取 inputConnection.getTextBeforeCursor(2000)
          → AiAction.prompt.format(text) + systemPrompt
          → 线程池 → EtaClient.chat(prefs, system, user)   ← HTTP POST {base}/v1/chat/completions
          → 主线程 showResult() → 结果候选 → 点击 replaceText / commitText
```

回填策略由 `AiAction.replaceSource` 决定：润色/翻译/精简/正式是「替换原文」（`setSelection` + `commitText` 覆盖），续写是「追加」，解释是「只展示不替换」。

**配置来源优先级**

```
SharedPreferences（用户填过）
  ↑ 覆盖
Eta 数据库快照（su 读 eta.db，只读打开 model_providers/provider_models）
  ↑ 覆盖
/sdcard/Android/data/com.eta.ime/files/config.json（侧载，免 root）
```

`configured = baseUrl && apiKey && model` 三者齐备才算配好；启动时若未配置就尝试侧载文件。

**更新**

```
Updater.check() → api.github.com/repos/{REPO}/releases/latest
              → tag_name 与 versionName 数字逐段比较
              → 设置页一行提示 → 用户点下载 → cacheDir → ApkProvider(content://…apk/xxx.apk)
              → Intent.ACTION_VIEW + FLAG_GRANT_READ_URI_PERMISSION → 系统安装器
```

## 线程模型

- 全部 UI 在主线程；`ui = Handler(Looper.getMainLooper())`
- AI 请求、更新检查、下载、Eta DB 读取都在 `Thread {}` 里，回主线程用 `ui.post`
- `requestSeq` 做请求序号，回来时序号不匹配就丢弃（防止上一次的慢响应覆盖新结果）

## 体积与依赖

- 运行期依赖只有 `kotlin-stdlib`（d8 时静态打进去，APK ≈1.1MB / dex ≈2.1MB）
- JSON 用系统 `org.json`，网络用 `HttpURLConnection`，数据库读快照用 `SQLiteDatabase`
- 不引 androidx，所以键盘视图全是原生 View + Canvas，没有 Material Components 的启动开销