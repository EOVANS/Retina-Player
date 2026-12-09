# AGENTS.md — Retina Player

Entry point for automated contributors. The single source of truth for scope, architecture
and acceptance criteria is [`AI超分插帧播放器-Codex开发文档.md`](./AI超分插帧播放器-Codex开发文档.md).
Read it (especially §0 "最高原则" and §10 "禁止事项") before every task.

## What this repo is

A fork of `mpv-android` (pinned upstream `2353421a`, 2026-12-06) that adds AI super
resolution (Anime4K GLSL) and, on supported Snapdragon devices, NPU frame interpolation
(ANVIL, milestone M3). Playback core, decoding and rendering are upstream code — do not
reimplement them.

## Hard rules

- Do not add third-party dependencies/models/shaders outside the approved list in §2.
- Do not modify mpv/FFmpeg C sources to toggle features; use mpv properties
  (`glsl-shaders`, etc.) through `MPVLib`.
- Never bundle the Qualcomm QNN runtime or commit it to git.
- Keep upstream file edits minimal; new project code lives in
  `app/src/main/java/is/xyz/mpv/enhancement/` and `app/src/main/java/is/xyz/mpv/ui/`.
- Keep `THIRD_PARTY.md` updated whenever a dependency or shader asset changes.

## Milestones (in order, do not skip acceptance)

1. **M1** base + UI skeleton — done in code: branding, enhancement entry/panel, status chip.
2. **M2** super resolution — Anime4K A/B/C wired via `glsl-shaders`; GSR intentionally
   reported as not integrated.
3. **M3** NPU interpolation — not implemented; `AnvilBridge.FEATURE_IMPLEMENTED = false`.
4. **M4** guard monitor (thermal/battery/frame drops) + HUD — not implemented yet.

## Build

Native build (Linux/macOS only, per upstream):

```sh
./buildscripts/download.sh
./buildscripts/buildall.sh --arch arm64 mpv
./buildscripts/buildall.sh --arch arm64
```

APK (requires JDK 17, SDK platform 36 and the native libs above):

```sh
java -classpath gradle/wrapper/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain :app:assembleDefaultDebug
```

Windows note: upstream native builds are unsupported. Local Windows builds use prebuilt
`libmpv`/`libplayer` `.so` files extracted from CI artifacts at the same pinned commit; never
ship those as release artifacts.

## Code map

- `enhancement/CapabilityDetector` — SoC/GLES/source/QNN detection.
- `enhancement/EnhancementManager` — profile state machine, mpv application, shader rollback.
- `enhancement/ShaderRepository` — asset copying and `glsl-shaders` chains.
- `enhancement/AnvilBridge` — QNN runtime presence stub (M3).
- `ui/EnhancementPanel` — player "增强" dialog.
