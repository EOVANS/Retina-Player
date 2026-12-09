# Third-party components

This file tracks every external component used by Retina Player, its pinned version and
license. Operations must keep this list in sync — do not add dependencies outside of the
approved list in the development document.

## Vendored code / assets

| Component | Source | Pinned revision | License |
|---|---|---|---|
| mpv-android (fork base) | https://github.com/mpv-android/mpv-android | `2353421a51399e751780e90ef594dd72f781ef26` (2026-12-06) | MIT (see `LICENSE`) |
| Anime4K GLSL (v4.0.1) | https://github.com/bloc97/Anime4K | `7684e9586f8dcc738af08a1cdceb024cc184f426` (2024-04-25) | MIT (`app/src/main/assets/shaders/anime4k/LICENSE`) |
| Snapdragon GSR 1 GLSL | https://github.com/SnapdragonStudios/snapdragon-gsr | `d926f074bcb9d714e179f1ce0fcb9ee2eeb5074e` (2025-10-16) | BSD-3-Clause (`app/src/main/assets/shaders/gsr/LICENSE`) |

Notes:
- The developer profile artwork and layout are reused from the author's INTENT app.
  Company logos identify the credited platforms and remain their owners' marks.
- Anime4K files are copied verbatim from `glsl/Restore` and `glsl/Upscale*`; only the `S`
  variants (mobile performance) are shipped. Mode chains are assembled in
  `ShaderRepository.kt`. Files keep their original MIT headers.
- GSR 1 shader sources are shipped **unedited** for the upcoming Qualcomm GPU path. They are
  **not** wired into mpv yet, so the "Live action (GSR)" option reports an explicit
  "not integrated" reason instead of silently degrading playback.

## Build-time dependencies (pinned by mpv-android's build scripts)

`buildscripts/include/depinfo.sh` pins: NDK r30, SDK platform 36, Lua 5.2.4, FFmpeg
(tracking mpv's `waf` requirements), libass (HarfBuzz 15.2.0, FriBidi 1.0.18, FreeType 2.15.0,
fontconfig 2.18.4, Unibreak 8.0.1), libplacebo, libxml2 2.15.4, mbedTLS 3.6.8, curl 8.23.0,
Dav1d. The exact upstream mpv commit is the one recorded by mpv-android at the pinned
revision above; it is not re-recorded here because CI checks out that revision.

## Not distributed

| Component | Reason |
|---|---|
| Qualcomm QNN / QAIRT runtime (`libQnnHtp.so`, `libQnnSystem.so`) | Commercial SDK; redistribution terms unconfirmed. Loaded opportunistically from the app's native lib dir or `files/qnn/`. Never committed to git. |
| mpv-android-anvil | Reference only at this stage (milestone M3). License to be confirmed before any porting. |
| smoothmotion-android | Reference only for thermal/battery fallback design (milestone M4). Not linked. |
| [COUI-Kit](https://github.com/ItosEO/COUI-Kit/tree/main) | MPL-2.0 design reference. Group, search and sheet layouts use Android Views. |

## Build environment note

The upstream native build is only supported on Linux and macOS (see
`buildscripts/README.md`). The local Windows checkout therefore builds the APK against the
prebuilt `libmpv`/`libplayer` shared objects produced by CI at the same pinned commit, for
development only. Release builds must run the full native build pipeline.
