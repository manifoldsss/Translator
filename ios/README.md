# 句中词 · iPhone 与 iPad

基于 Android 本地开发版的 SwiftUI 工程，面向 iOS 和 iPadOS 27。iPad 宽窗口可在左侧点选原图，在右侧看译文。窄窗口和辅助功能大字体使用单栏。

## 从阅读到查词

1. 在「设置」选用自备 API、ChatGPT 订阅、Apple 或 Google 离线翻译。在线查询前需要配置账号或密钥和模型。
2. 从相册导入截图，从另一窗口拖入图片，或通过系统选择器开启[屏幕捕获](https://developer.apple.com/documentation/screencapturekit/capturing-screen-content-on-ios)。分屏时点「截取当前画面」。切回句中词后也可以尝试读取返回前的画面。系统授权可随时停止。
3. 在图内点选段落，双指缩放或拖动查看细节。识别不到完整条目时，使用「调整选区」逐行增删。只有主动点「用 AI 检查选区」才会向在线引擎发送附近候选行。
4. 点原文中的词查看释义、例句和发音。离线翻译只提供译文。点词卡上的问号可查看真人录音的来源和许可。已收藏的内容独立保留。
5. 可以直接粘贴或拖入文字，确认后点「翻译」。也可以从其他应用分享一段文字或一张截图，或通过[系统翻译入口](https://developer.apple.com/documentation/translationuiprovider/preparing-your-app-to-be-the-default-translation-app)读取选中文字。

iPad 版在句中词的画面上取词，不会在其他应用中放置悬浮球。屏幕捕获期间只留最近一帧和用户正在阅读的静态画面，不保存录像。锁屏、切换应用的动画或受保护内容可能影响结果。

## 数据与服务

- Vision 在本机识别文字。在线翻译会发送选中的原文，查词时包含上下文。英文在线发音会按词请求 Wikimedia Commons。截图不传给翻译引擎。
- 三个入口使用同一 App Group `group.app.wordlens.reader`，历史和生词使用 SwiftData，密钥和会话凭据放在钥匙串。历史保留最近 100 条。主动重译会更新对应记录并保留收藏。失败时保留旧结果。
- 订阅使用[开源客户端登录流程](https://developers.openai.com/siwc/token-sharing-open-source/sign-in)和[流式 Responses 接口](https://developers.openai.com/siwc/token-sharing-open-source/models-and-inference)。当[服务限额或暂时不可用](https://developers.openai.com/siwc/token-sharing-open-source/errors-and-recovery)时，仅在启用自动切换的情况下按顺序尝试备用服务。备用 API 可能单独计费。
- 费用按服务返回的用量和查询时的单价估算，无法涵盖未返回用量的请求。已保存的结果可直接打开。
- [Google ML Kit](https://developers.google.com/ml-kit/language/translation/ios) 仅接入主应用的设备构建。两个扩展可使用 Apple 已安装的语言或在线服务。

## 开发与验证

项目配置源文件为 [project.yml](project.yml)。生成的 Xcode 工程、工作区和 Pods 不提交。改动配置后重新生成。Windows 上可直接查看独立分支的 [GitHub Actions](../.github/workflows/ios.yml) 结果。

| 目录 | 用途 |
| --- | --- |
| `Core` | 分段、校正、提示词、登录回调和响应解析 |
| `Shared` | 识别、阅读卡、翻译、发音、缓存和计费 |
| `App` | 主界面、屏幕捕获、账号、离线包和设置 |
| `Share`、`Translator` | 分享与默认翻译扩展 |
| `Tests`、`PlatformTests` | macOS 核心测试与 iPad 宿主测试 |

在配有 Xcode 27、XcodeGen 和 CocoaPods 的 macOS 上，从本目录运行核心测试和完整设备构建。

```sh
swift test
xcodegen generate
pod install --deployment
xcodebuild -workspace WordLens.xcworkspace -scheme WordLens -destination 'generic/platform=iOS' CODE_SIGNING_ALLOWED=NO build
```

iPad 模拟器测试在单独的干净检出目录运行，只执行 `xcodegen generate`，再用生成的 `WordLens.xcodeproj` 运行 `ReaderTests`。该目标不加载 Google 设备二进制，系统 SDK 缺少 ScreenCaptureKit 时也不展示捕获入口。完整设备构建单独检查应用和两个扩展的打包结果。

## 真机待验

- 横竖屏和分屏下，在真实应用中点选密集评论、短帖和长文，检查段落与手动补行。
- 屏幕捕获授权、切回前的画面、分享和系统翻译入口，共享容器和钥匙串访问。
- 订阅登录回调、真实在线流式请求、离线包下载和删除、英美发音。测试不会使用私人账号或产生翻译费用。
