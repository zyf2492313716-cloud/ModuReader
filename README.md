# 墨读 ModuReader

安卓端的日漫生肉阅读与翻译工具。OCR 在手机上本地跑，翻译可以接通义千问 MT、OpenAI 兼容接口、DeepL 等多家服务。

## 下载安装

支持 Android 8.0 及以上。

**直接下载：[ModuReader-1.5.0.apk](https://github.com/zyf2492313716-cloud/ModuReader/releases/download/v1.5.0/ModuReader-1.5.0.apk)**（在安卓手机浏览器打开这个链接，会自动开始下载）

如果直链没有开始下载，就手动走下面三步：

1. 用安卓手机浏览器打开下载页：[Releases](https://github.com/zyf2492313716-cloud/ModuReader/releases/latest)
2. 在 v1.5.0 下面展开 **Assets**，点 `ModuReader-1.5.0.apk`。
3. 下载完成后点开 APK；如果提示“禁止安装未知应用”，点提示里的“设置”，打开“允许安装未知应用”后返回继续安装。

认准仓库 `zyf2492313716-cloud/ModuReader`，GitHub 上还有别的同名项目，不要下错。

## 功能

- 本地书架：支持导入图片、ZIP、CBZ，也可以从相册、文件管理器或其他应用的分享入口直接打开
- 网页模式：内置浏览器打开漫画网页，抓取页面图片后导入书架并翻译
- 端侧 OCR：ONNX Runtime 加载 PP-OCRv6 漫画检测与识别模型，支持竖排、横排和语言判断，过滤拟声词
- 多翻译服务：彩云小译、火山翻译、必应、MyMemory、谷歌翻译等免 Key 接口；通义千问 MT、DeepSeek、豆包、Kimi、智谱 GLM、硅基流动、OpenAI、Gemini、Claude、DeepL、百度翻译、有道智云，以及任意 OpenAI 兼容接口
- 阅读与排版：识别结果缓存在本机，可逐格调整字号、字色、描边和旋转，支持隐藏单格、画面压暗、重新识别本页
- 翻译辅助：术语表、自动预翻下一页、本页朗读
- 导出与分享：把当前页的译文合成 PNG 保存到相册，或调用系统分享发送

## 版本

当前版本 1.5.0，安装包见 GitHub Releases。

## 构建

需要 JDK 17 和 Android SDK 35。Android SDK 路径通过 `ANDROID_HOME` 环境变量或项目根目录的 `local.properties` 指定。

Windows：

```powershell
.\gradlew.bat assembleDebug
```

macOS / Linux：

```bash
./gradlew assembleDebug
```

产物位于 `app/build/outputs/apk/debug/app-debug.apk`。

## 权限与隐私

应用只申请联网权限。OCR、书籍文件、识别缓存、译文缓存和用户填写的 API Key 都保存在本机。使用在线翻译时，识别出的文字会发送给用户选择的翻译服务；应用本身不提供服务器，也不收集账号或设备信息。

部分免 Key 翻译接口来自社区公开接口，可能随时失效或限流，只适合学习与个人使用。需要稳定服务时，请在设置里改用各家的官方 API Key 或自定义接口。

## 声明

本项目仅供学习与个人使用。漫画、图片和文字的版权归原作者及权利人所有，请只处理你有权使用的素材。翻译结果由第三方服务生成。