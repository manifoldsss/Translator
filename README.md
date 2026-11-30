# 句中词

Android 英文阅读工具。在支持文本选择的应用里选中原文，点「翻译」，即可查看中文译文、点词释义和详细学习。悬浮球支持剪贴板，也可以配合用户手动开启的无障碍服务点选正文。

## 本地运行

用 Android Studio 打开项目根目录，安装 Android SDK Platform 37 和 Build Tools 36.0.0，使用项目自带的 Gradle Wrapper。Windows 在 PowerShell 中运行：

```powershell
.\gradlew.bat :app:assembleDebug
```

调试安装包位于 `app/build/outputs/apk/debug/app-debug.apk`。启动应用后，在翻译设置中填写兼容 Chat Completions 的 HTTPS 根地址、模型 ID 和自己的 API Key。

## 数据与费用

设置中可选 LLM 或 Google 离线，两种引擎共用原文和目标语言设置。原文默认英语，可自动识别或手动选择。目标语言默认跟随系统，按系统语言的优先顺序选择支持的语言，否则使用简体中文。使用 LLM 时，点选的原文会发送到用户配置的翻译服务。API Key 使用 Android Keystore 加密后保存在设备上。

Google 离线翻译由 [Google Translate](https://translate.google.com/) 的离线模型提供，通过 [ML Kit](https://developers.google.com/ml-kit/language/translation) 接入。使用前在设置的「Google 离线翻译包」下载所需语言。原文和译文在设备上处理，ML Kit 可能联网下载模型、获取更新并发送运行指标。

本地数据库保留最近 100 条查询，按引擎和模型复用结果。LLM 费用按响应中的 token 数及用户填写的单价估算。
