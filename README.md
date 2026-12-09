# Retina Player

基于 [mpv-android](https://github.com/mpv-android/mpv-android) 的极简 Android 视频播放器，专注本地播放与画质增强。

## 功能

- 完整继承 mpv-android 播放能力：硬件/软件解码、libass 字幕、手势控制、后台播放、画中画、网络流。
- AI 超分：Anime4K v4.0.1 的 A/B/C 三档，通过 mpv `glsl-shaders` 接入，着色器失败时自动回退。
- 播放器「增强」面板：选项使用通俗中文，专业名词以灰色小字注释，逐项标明可用性与不可用原因。
- 进阶设置黑名单：通过系统文件管理器选择要屏蔽的文件或文件夹，不再手动输入。
- 首次启动引导页。
- 极简黑白品牌与深色悬浮底部导航。

## 功能状态

| 能力 | 状态 |
|---|---|
| Anime4K 超分 A/B/C | 可用 |
| 骁龙 GSR 实拍超分 | 尚未集成（面板中明确标注） |
| ANVIL NPU 插帧 | 尚未集成（M3） |
| 温控 / 掉帧守卫与 HUD | 规划中（M4） |

未实现的能力不会伪造效果，增强面板会如实显示「尚未集成」。

## 下载

从 [Releases](https://github.com/EOVANS/Retina-Player/releases) 下载最新 APK：

- `app-default-universal-release.apk`：全架构通用
- `app-default-arm64-v8a-release.apk`：64 位 ARM 专用，体积更小

## 安装注意

- 包名为 `is.xyz.mpv`，与官方 mpv-android 相同；安装前请先卸载官方版或旧调试版。
- 最低支持 Android 8.0（API 26），targetSdk 36。
- 使用独立签名密钥，无法覆盖安装官方版本。

## 构建

Windows 本地构建使用与固定上游提交（`2353421a`）一致的预编译 `libmpv` / `libplayer`；正式原生构建需在 Linux/macOS 进行：

```sh
./buildscripts/download.sh
./buildscripts/buildall.sh --arch arm64 mpv
./buildscripts/buildall.sh --arch arm64
```

生成 APK：

```sh
java -classpath gradle/wrapper/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain :app:assembleDefaultRelease
```

Release 签名依赖根目录的 `keystore.properties`（未入库，请自行配置）。

## 致谢与许可

- 播放核心来自 [mpv-android](https://github.com/mpv-android/mpv-android)（MIT）。
- 超分着色器 [Anime4K](https://github.com/bloc97/Anime4K)（MIT）；GSR 着色器（BSD-3-Clause）已随包但尚未接入。
- 完整第三方清单见 [THIRD_PARTY.md](./THIRD_PARTY.md)。
- 本项目贡献以 MIT 许可发布，见 [LICENSE](./LICENSE)。
