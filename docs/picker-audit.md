# 句中词点选回归记录

以提交 `41a0991` 的 OCR 及分段实现为基线，用同一测试程序、同一批截图和同一台 API 37 x86_64 模拟器回放。基线的 OCR 类只在测试包内改名编译。网页节点直读单独验证。

## 页面样本

| 测试对象 | 关注点 | 基线 | 本次 |
| --- | --- | ---: | ---: |
| 9 张公开网页截图 | 换行链接、内联代码、短标题、密集小字、评论相邻 | 30/45 | 45/45 |
| 7 张历史问题截图 | 评论作者、时间、点赞、按钮、正文被遮 | 18/33 | 30/33 |
| Android 绘制的模拟信息流 | 短帖两段、正文 @ 提及、多行回复、超短评论、互动数据 | 8/13 | 13/13 |

网页用移动视口、3 倍像素密度截取。390×844 组包含 [Android Toast](https://developer.android.com/guide/topics/ui/notifiers/toasts?hl=en)、[MDN strong](https://developer.mozilla.org/en-US/docs/Web/HTML/Reference/Elements/strong)、[Wikipedia OCR](https://en.wikipedia.org/wiki/Optical_character_recognition)、[Hacker News](https://news.ycombinator.com/item?id=8863)、[Alice’s Adventures in Wonderland](https://www.gutenberg.org/files/11/11-h/11-h.htm) 和 [W3C 对比度说明](https://www.w3.org/WAI/WCAG22/Understanding/contrast-minimum.html)。412×862 组使用深色偏好，包含 [MDN 链接](https://developer.mozilla.org/en-US/docs/Web/HTML/Reference/Elements/a)、[Android Snackbar](https://developer.android.com/develop/ui/views/notifications/snackbar?hl=en) 和 [Frankenstein](https://www.gutenberg.org/files/84/84-h/84-h.htm)。

78 个点位含 66 次点正文和 12 次点非正文。英文正文匹配归一化后的开头、结尾和指定关键词，非正文要求返回空。模拟的多段短帖还检查空行。多次点击同一段分别计数。这批样本参与了调优，只衡量这些点位的取段结果，不能用来推算逐字正确率或全量用户成功率。

同一张历史截图的 3 次点击仍未通过。浮层压住最后一行的字母下缘，末词 `gratitude` 识别为 `aratitude`。保留原断言，不用词表猜测被遮文字。

## 耗时

| 场景 | 次数 | 基线 P50 / P90，毫秒 | 本次 P50 / P90，毫秒 |
| --- | ---: | ---: | ---: |
| 有分隔线，内容变化 | 15 | 512.4 / 524.1 | 239.1 / 273.7 |
| 有分隔线，重复点击 | 30 | 46.2 / 52.8 | 25.8 / 40.6 |
| 无分隔线，内容变化 | 8 | 509.5 / 515.4 | 467.0 / 495.9 |
| 无分隔线，重复点击 | 16 | 46.1 / 52.0 | 40.5 / 41.7 |

模拟输入 1080×2260。先预热内置拉丁文识别器，每轮更换点击卡片内的数字及页码，再在同一张图上点两次。计时从复制测试位图到收到取文回调，含线程调度，不含系统截图、网络筛选、翻译或渲染。带分隔线场景中，主线程发起一次 `PassageOcr.read` 的同步耗时中位数从 43.0 降至 0.4 毫秒。数据会受模拟器负载影响。

## 重启模拟器后的复测

刚启动模拟器时，新版单独运行，有分隔线和整屏两种场景的换页中位数分别为 588.6 和 806.9 毫秒。待系统稳定后，把两套实现放进同一个临时测试包，先旧后新连续测量，输入和次数与上表一致。

| 场景 | 基线 P50 / P90，毫秒 | 本次 P50 / P90，毫秒 |
| --- | ---: | ---: |
| 有分隔线，内容变化 | 569.6 / 631.4 | 235.2 / 245.2 |
| 有分隔线，重复点击 | 57.6 / 61.6 | 32.7 / 40.1 |
| 无分隔线，内容变化 | 553.1 / 575.0 | 523.0 / 573.6 |
| 无分隔线，重复点击 | 57.2 / 61.0 | 50.3 / 52.9 |

两轮对照中，提速最明显的是有明确分隔线、能缩小识别范围的信息流。整屏换页的收益较小，真机表现需要单独测量。测试没有测量密排小字使用较高分辨率时的耗时。

## 如何复测

在测试模拟器上运行。常规测试由代码绘制信息流并加载本地 HTML，不需要账号、网络、个人截图或额外测试库。使用目标模拟器的实际序列号替换下方占位符。

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest --offline
$device = 'emulator-XXXX'
adb -s $device install -r app/build/outputs/apk/debug/app-debug.apk
adb -s $device install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s $device shell am instrument -w app.wordlens.reader.test/app.wordlens.reader.PickerChecks
```

检查输出的 Geometry、Generated、Cache、WebView 四项。Cache 覆盖同坐标换正文以及同屏换卡片。WebView 用 Chromium 实际提供的无障碍节点检查链接、粗体、代码、列表、中文标点和内联按钮。测试结果不替代真机的系统截图授权、厂商浏览器兼容性及非拉丁文识别包测试。

要扩展截图测试，可以在本机用临时 Gradle 初始化脚本把样本目录加入 `androidTest.assets`，仅在测试命令中加 `-e pages true`。样本目录含截图和 UTF-8 文本 `cases.tsv`。每行按竖线分隔文件名、开头、结尾、关键词以及空格分隔的坐标对。测试代码把每个坐标乘 3 转换为截图像素。开头为 `-` 表示该点必须返回空。下例的坐标适用于本次本机截图。

```text
toast.png|if your app is|better app experience|snackbar|157,430 54,451 145,502
hn.png|-|||112,181 111,514
```

本次临时脚本为 `build/pages.init.gradle`，样本和脚本仅保留在本地构建目录。重新抓取时应先核对页面排版和点位。请勿把含个人内容的截图放进应用资源或提交到仓库。
