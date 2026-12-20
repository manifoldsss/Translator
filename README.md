# 句中词

Android 划词和阅读翻译工具。可在其他应用中选择或分享文字，也可以通过悬浮球翻译剪贴板，配合点选服务读取屏幕上的正文和评论。支持分享截图后点选识字。使用 AI 翻译时，点词可查看读音、常见释义和此处义，点「更多例句」可对照不同用法，还可以收藏生词。

<img src="docs/wordlens-demo.gif" width="320" alt="句中词操作演示：打开短帖，点选正文翻译，查看单词详解并收藏到生词本">

## 下载安装

在 [GitHub Releases](https://github.com/manifoldsss/Translator/releases) 下载签名 APK，支持 Android 6.0 及以上。悬浮球需要授予显示在其他应用上层的权限，点选正文可按需开启无障碍服务。通过悬浮球截图取文需要 Android 11 及以上。

如果之前装的是本地调试版，首次切到发布版需要先卸载调试版，卸载会清除它的本地设置、历史和生词。之后可使用相同发布签名的 APK 覆盖更新。

## 本地运行

用 Android Studio 打开项目根目录，安装 Android SDK Platform 37 和 Build Tools 36.0.0，使用项目自带的 Gradle Wrapper。Windows 在 PowerShell 中运行：

```powershell
.\gradlew.bat :app:assembleDebug
```

调试安装包位于 `app/build/outputs/apk/debug/app-debug.apk`。

## 数据与费用

在「设置 → 翻译」可选 LLM 或离线翻译。两种模式共用语言设置。原文默认英语，可自动识别或手动选择。目标语言默认跟随系统，按系统语言的优先顺序选择支持的语言，否则使用简体中文。

离线模式默认内置英语和简体中文双向翻译。安装后即可在断网时翻译文字，首次加载需要支持 WebAssembly SIMD 的 Android 系统 WebView。切换方向会重新加载模型。截图识字包仍需单独管理。

在首页点原文语言或目标语言可直接更改。进入「设置 → LLM 配置」，在「账号与接口」中任选一种接入方式。

- **ChatGPT 订阅（试用）**　点击「使用 ChatGPT 登录」，在系统浏览器中授权使用订阅额度，返回句中词选择模型后生效。可用性取决于账号权限和浏览器能否访问本机回调地址。请求直连 OpenAI，消耗订阅额度或点数，可在 [ChatGPT 用量设置](https://chatgpt.com/settings/usage) 管理。退出登录不会触发自动切换。
- **自定义 API**　填写兼容 Chat Completions 的 HTTPS 根地址、模型 ID 和 API Key，点击「保存并使用 API」。切换到 ChatGPT 后会保留这份配置。

「设置 → 翻译 → LLM 配置 → 备用翻译引擎」中的自动切换默认关闭。开启后，主引擎遇到额度限制或临时故障时，应用会按顺序尝试你加入列表的 API。各服务商可能单独收费。也可以仅使用离线翻译作为备用，支持基础翻译，不提供 AI 词典释义和更多例句。

自动切回按服务端给出的等待时间执行。未指定时，额度限制等待 15 分钟，临时故障等待 1 分钟。到期后在下次需要请求时重试，不在后台轮询。可在翻译卡上点「重试主引擎」。

所选原文和查词上下文会发送给实际调用的 LLM 服务。开启实验性的 LLM 筛选后，点选范围不明确时，附近的少量 OCR 候选文字只发给主引擎。API Key 和 ChatGPT 授权凭据使用 Android Keystore 加密后保存在设备上。

内置中英互译通过 Bergamot 在本机运行，模型随 APK 提供。其他语言组合以及关闭「内置中英互译」后的中英翻译使用 [Google ML Kit](https://developers.google.com/ml-kit/language/translation)。使用 Google 前请在「Google 离线翻译包」下载所需语言。删除 Google 中文包不影响内置模型。ML Kit 可能联网下载模型、获取更新并发送运行指标。

英文查词卡上的「美」「英」可分别播放美式和英式发音。AI 模式下，打开查词卡时会在后台准备两种口音的录音。缓存未命中时会向 [Wikimedia Commons](https://commons.wikimedia.org/) 请求该单词的发音文件，不发送原句。点问号可查看来源和每条录音的署名与许可链接。设备最多缓存 128 条录音，可通过系统的清除应用缓存功能删除。缺少录音时尝试同口音的本机语音，Google 离线模式只使用缓存和本机语音。不同词性或时态的同形词暂未区分读音。

英音文件索引来自 [Wikimedia Commons 英式英语发音分类](https://commons.wikimedia.org/wiki/Category:British_English_pronunciation)，只包含单词、文件名和校验值。可在项目根目录用 PowerShell 7 运行 `tools/update-uk-recordings.ps1` 更新。各录音遵循对应文件页所列许可。

本地数据库保留最近 100 条查询，按引擎和模型复用结果。「历史 → 用量」显示 Token 统计。仅自定义 API 按模型单价估算费用。

## 许可证

句中词的项目代码采用 [Apache License 2.0](LICENSE)。第三方素材和依赖适用各自的许可证或使用条款。

- 底部导航使用 Google Material Symbols Rounded 图标。[图标来源与许可声明](app/src/main/assets/licenses/material-symbols.txt)
- 内置中英翻译使用 [Bergamot](https://github.com/browsermt/bergamot-translator) 和 [Mozilla 翻译模型](https://github.com/mozilla/translations)。[来源、版本和校验值](app/src/main/assets/licenses/bergamot.txt) · [MPL 2.0](app/src/main/assets/licenses/bergamot-MPL-2.0.txt)
- OCR、语言识别和 Google 离线翻译使用 Google ML Kit。[ML Kit 使用条款](https://developers.google.com/ml-kit/terms)
