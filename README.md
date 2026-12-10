# 句中词

Android 划词和阅读翻译工具。可在其他应用中选择或分享文字，也可以通过悬浮球翻译剪贴板，配合点选服务读取屏幕上的正文和评论。支持分享截图后点选识字。翻译卡里可以点词查看句中义和详细释义，并收藏生词。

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

在「设置 → 翻译」可选 LLM 或 Google 离线，两种引擎共用原文和目标语言设置。原文默认英语，可自动识别或手动选择。目标语言默认跟随系统，按系统语言的优先顺序选择支持的语言，否则使用简体中文。使用 LLM 时，在「LLM 配置」填写兼容 Chat Completions 的 HTTPS 根地址、模型 ID 和 API Key。选中的原文会发给该服务。开启实验性的 LLM 筛选后，点选范围不明确时，附近的少量 OCR 候选文字也会发给该服务。API Key 使用 Android Keystore 加密后保存在设备上。

Google 离线翻译由 [Google Translate](https://translate.google.com/) 的离线模型提供，通过 [ML Kit](https://developers.google.com/ml-kit/language/translation) 接入。使用前在设置的「Google 离线翻译包」下载所需语言。原文和译文在设备上处理，ML Kit 可能联网下载模型、获取更新并发送运行指标。

本地数据库保留最近 100 条查询，按引擎和模型复用结果。可在「历史 → 用量」查看 Token 统计及费用估算，并调整模型单价。

## 许可证

句中词的项目代码采用 [Apache License 2.0](LICENSE)。第三方素材和依赖适用各自的许可证或使用条款。

- 底部导航使用 Google Material Symbols Rounded 图标。[图标来源与许可声明](app/src/main/assets/licenses/material-symbols.txt)
- OCR、语言识别和离线翻译使用 Google ML Kit。[ML Kit 使用条款](https://developers.google.com/ml-kit/terms)
