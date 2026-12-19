# 句中词 · iPhone 与 iPad

基于 Android 本地开发版转写的 SwiftUI 工程，目标系统为 iOS / iPadOS 27。iPad 宽窗口左右对照原图和译文，窄窗口使用单栏。

## 入口和数据

- 主应用支持导入截图、粘贴、拖放和系统授权的屏幕捕获。只在本机保留最近一帧供点选识别。通过系统选择器开始捕获，回到句中词在画面上点选。无法在其他应用上显示 Android 式悬浮球或拦截触摸。
- 分享扩展接收文字或单张图片，系统翻译扩展接收选中文字。两个扩展与主应用共用阅读卡和数据。Google 离线包由主应用管理，扩展可以用 Apple 已安装的语言。
- Vision 在本机识别文字。在线引擎会收到选中的原文，点词查询包含上下文。主动使用 AI 校正才会额外发送附近候选行。在线发音会按词查询 Wikimedia。
- App Group 使用 `group.app.wordlens.reader`，包含本地历史、生词和设置。凭据保存在钥匙串。费用按服务返回的用量和配置单价估算。

## 验证

在装有 Xcode 27、XcodeGen 和 CocoaPods 的 macOS 环境中，从本目录执行以下命令。可在 [GitHub Actions](../.github/workflows/ios.yml) 查看相同流程。

```sh
swift test
xcodegen generate
pod install --deployment
xcodebuild -workspace WordLens.xcworkspace -scheme WordLens -destination 'generic/platform=iOS' CODE_SIGNING_ALLOWED=NO build
```

`Core` 为可独立测试的分段、校正、提示词与响应解析逻辑。`Shared` 供三个入口共用。`App` 包含主界面、屏幕捕获、账号和设置。修改工程配置请编辑 `project.yml`，再生成工程。

## 真机待验

1. 横竖屏与分屏下点选密集评论、两段短帖和长文，检查手动补行及返回原图。
2. 验证屏幕捕获授权与停止、分享和系统翻译入口、三入口的数据共享。
3. 验证订阅登录回调、在线流式翻译、离线包下载和删除、英美发音。无签名构建不覆盖这些操作。

参考 [Apple 屏幕捕获](https://developer.apple.com/documentation/screencapturekit/capturing-screen-content-on-ios)、[系统翻译扩展](https://developer.apple.com/documentation/translationuiprovider/preparing-your-app-to-be-the-default-translation-app)和 [ML Kit 离线翻译](https://developers.google.com/ml-kit/language/translation/ios)。
