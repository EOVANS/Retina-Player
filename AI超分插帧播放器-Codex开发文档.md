# AI 超分 + 插帧安卓视频播放器 — Codex 开发文档 v1.0

> 本文档是唯一开发依据，供 Codex/TREA/Harness 独立执行。配套入口文件见同目录 `AGENTS.md`。
> 状态：Final（性能数据为上游项目自述，未独立复测，验收以真机实测为准）

---

## 0. 最高原则（每个任务开始前重读）

1. **不重复造轮子。** 播放内核、超分算法、插帧模型、推理运行时全部复用开源项目。本项目的工作只有两类：**功能整合** 与 **UI 构建**。
2. 禁止自研：解码器、渲染管线、超分/插帧算法、运动估计算法、推理框架。发现"需要自己写算法"时，停下来在本文档第 2 节的依赖清单里找替代，找不到就上报，不要动手写。
3. 允许自研：能力检测与降级调度、shader/模型资产管理、设置与档位 UI、播放器 UI 改造、热/电量保护逻辑（可参考 smoothmotion-android 的实现思路）。
4. 上游代码以 **fork / git submodule / 源码拷贝+注明来源** 三种方式引入，每个引入的第三方文件保留原始 LICENSE 头。

---

## 1. 项目概述

### 1.1 一句话定位
基于 mpv-android 的本地视频播放器，提供"AI 超分辨率 + AI 插帧"画质增强，按设备能力自动分级降级。

### 1.2 V1 目标（量化）
- 全机型：1080p H.264 播放 + Anime4K/GSR 着色器超分，丢帧率 < 1%（中端 GPU 参考骁龙 7 系）（目的在于确保在中端设备能完美运行）。
- 骁龙 8 Gen2+ 机型：1080p H.264 30→60fps NPU 插帧（ANVIL 路线），端到端处理延迟目标 ≤ 33ms。（目的在于确保在高通特别优化的设备上能运行）。
- 温控/低电量场景自动降级，不允许出现持续发热降频后仍满负载运算。

### 1.3 非目标（V1 明确不做）
- iOS / 桌面端；在线视频源解析（爱优腾等）；弹幕；投屏（选择开源的 chrome cast 项目，严禁自研）。
- Pixelworks MotionEngine、高通 AFME/Adreno Neural Fusion 的接入——**均为 OEM/游戏引擎专属，无第三方 API，禁止在这上面花时间**。
- GAN 类重型超分（Real-ESRGAN 等）实时化——移动端算力不可行，仅可作为 V2 离线增强功能候选。
- HEVC/AV1 的 NPU 插帧（ANVIL 依赖 H.264 码流运动矢量，其他编码走降级）。

### 1.4 已确认决策与关键假设
- 平台：**仅 Android（用户已确认，2026-12-07）**，minSdk 26（Android 8.0），targetSdk 34。不做 iOS/桌面/鸿蒙，所有依赖选型只考虑安卓生态。
- 片源：本地文件 + 直链 URL（http/https/WebDAV 沿用 mpv 能力）。
- UI：在 mpv-android 现有 Kotlin + XML 界面上改造，不重写播放器框架。

---

## 2. 开源依赖清单（唯一允许引入的外部项目）

| # | 项目 | 用途 | 引入方式 | 许可（分发前逐一核对仓库 LICENSE 原文） |
|---|------|------|----------|------|
| D1 | `mpv-android/mpv-android` | 播放基座（libmpv + JNI + GL 渲染 + 现成 UI） | fork 后在其上开发 | mpv 为 LGPL-2.1+（含 GPL 组件时整体 GPL）；mpv-android 许可以仓库为准 |
| D2 | `mpv-player/mpv` | 上游内核，`glsl-shaders` 属性机制 | 随 D1 构建脚本，不单独引入 | LGPL-2.1+ / GPL |
| D3 | `bloc97/Anime4K` | GLSL 实时超分着色器（动漫/通用） | 拷贝 `glsl/` 目录所需 .glsl 到 assets | MIT |
| D4 | `SnapdragonStudios/snapdragon-gsr` | 高通官方单遍空间放大着色器（实拍内容） | 拷贝 GLSL 版本；GLES 3.1 两遍管线实现参考 `moonlight-android` PR #1567 | 以仓库为准（BSD 系） |
| D5 | `NihilDigit/mpv-android-anvil` | ANVIL NPU 插帧（CPU MV 提取 + GPU warp + QNN HTP INT8） | 参考其 patch，将改动移植到我们的 fork | 以仓库为准，**移植前必须确认** |
| D6 | Qualcomm QAIRT/QNN SDK | Hexagon NPU 运行时（D5 依赖，≥2.42.0） | 开发者手动下载后放入 `app/libs/qnn/`，不入库不进 git | 商业 SDK，**再分发条款需人工确认**，V1 可做成"用户侧手动放置/首次下载"规避 |
| D7 | `Ivorisnoob/smoothmotion-android` | **仅作代码参考**：热/电量/丢帧自动回退逻辑、GPU MEMC shader 思路 | 不直接依赖（它是 Media3 体系，与 mpv 基座不兼容） | 以仓库为准 |
| D8 | `nihui/rife-ncnn-vulkan` + `Tencent/ncnn` | V2 可选：通用 GPU 插帧兜底 | V1 不引入 | BSD-3（ncnn）/ MIT（rife-ncnn-vulkan） |

版本锁定要求：D1 fork 时记录 upstream commit hash；D3/D4 记录拷贝时的 commit；全部写入 `THIRD_PARTY.md`。

---

## 3. 架构设计

### 3.1 处理管线（目标形态）

```
MediaCodec 硬解 (libmpv)
   │  H.264 码流运动矢量 ──────────────┐ (仅 ANVIL 路线提取)
   ▼                                  ▼
mpv VO (OpenGL ES)              ANVIL 插帧模块
   │                            CPU: MV densify
   │                            NPU: 残差网络精修 (QNN HTP INT8)
   │                            GPU: Vulkan warp 合成中间帧
   ▼                                  │
GLSL 超分 pass ◄──────────────────────┘
(Anime4K 多 pass / GSR 单 pass，二选一)
   ▼
上屏 (SurfaceView + mpv render API)
```

顺序原则：**先插帧、后超分**（在低分辨率上插帧，避免光流计算量随超分放大 4 倍）。

### 3.2 模块划分与目录（基于 mpv-android 真实结构扩展）

```
app/src/main/
├── java/is/xyz/mpv/
│   ├── MPVLib.kt / MPVView.kt / BaseMPVView.kt   # 上游文件，尽量少改
│   ├── PlayerActivity.kt                        # 改：接入档位切换 UI、能力提示
│   ├── SettingsActivity.kt / Preferences.kt     # 改：新增增强设置组
│   ├── enhancement/                             # ★ 新增：本项目核心自研区
│   │   ├── CapabilityDetector.kt                # SoC/GLES 版本/编码器/温控检测
│   │   ├── EnhancementManager.kt                # 档位状态机 + 降级调度（唯一调度入口）
│   │   ├── ShaderRepository.kt                  # assets shader 清单、模式预设→mpv 属性
│   │   ├── AnvilBridge.kt                       # JNI 桥：加载 QNN 运行时、开关插帧
│   │   └── GuardMonitor.kt                      # 热状态/电量/丢帧率监控与自动回退
│   └── ui/                                      # ★ 新增：档位面板、性能 HUD 等自定义 View
├── assets/
│   ├── shaders/anime4k/                         # D3 拷贝，保留 LICENSE
│   └── shaders/gsr/                             # D4 拷贝
├── jni/                                         # ANVIL native（参考 D5 移植）
└── res/                                         # UI 改造
THIRD_PARTY.md                                   # 依赖清单 + commit + license
docs/                                            # 本文档 + AGENTS.md 入 repo
```

### 3.3 数据流（无后端、无数据库）
- 设置持久化：SharedPreferences（沿用上游 Preferences 机制），key 前缀 `enh_`。
- 运行时状态：EnhancementManager 持有单一 StateFlow<EnhancementState>，UI 只观察不直改。
- 与 mpv 交互一律走 `MPVLib.setPropertyString("glsl-shaders", ...)` 等属性接口，**禁止改 mpv C 源码实现开关**。

---

## 4. 功能模块与里程碑（按序执行，每个里程碑验收通过才进下一个）

### M1 — 基座跑通 + UI 骨架（预计工作量占比 25%）
任务：
1. fork mpv-android，按其 README 构建出可播放 APK（NDK/SDK 版本按上游要求锁定）。
2. 品牌化改造：应用名、图标、主题色；文件列表页沿用上游。
3. 播放器界面新增"画质增强"入口按钮（先占位，弹面板显示"未启用"）。
4. 建立 `THIRD_PARTY.md` 与 CI（`./gradlew assembleDebug` 通过即绿）。

验收：本地 1080p H.264 / HEVC 文件正常播放、 seek、字幕、音轨切换无回归。

### M2 — 超分整合（预计 30%）
任务：
1. 拷贝 Anime4K glsl（Mode A/B/C 三档预设）与 GSR shader 进 assets。
2. ShaderRepository：预设 → `glsl-shaders` 属性值映射；支持运行时切换/清空（清空即关闭超分）。
3. UI：增强面板加"超分"区——关闭 / 动漫模式（A/B/C）/ 实拍模式（GSR）。
4. 异常路径：shader 编译失败（mpv 日志捕获）→ 自动清空 shader + Toast「当前设备不支持此模式」。

验收：同一 480p 动漫片源，开/关 Anime4K 肉眼可见线条增强；开关切换 ≤ 1s 生效不卡顿；GSR 在 Adreno 机型 1080p→屏幕分辨率丢帧 < 1%。

### M3 — NPU 插帧整合（预计 30%，风险最高）
任务：
1. 通读 D5（mpv-android-anvil）实现，将其 ANVIL patch 移植到我们的 fork；QNN 运行时按 D6 方式外置加载（dlopen，缺失时优雅禁用）。
2. CapabilityDetector 判定插帧可用性：骁龙 SoC 白名单（8 Gen2/3/Elite 起步）+ H.264 + 分辨率 ≤ 1080p + QNN 库存在。
3. UI：增强面板加"插帧"区——关闭 / 自动（推荐）/ 强制开（仅调试构建可见）。不可用时显示原因（如「仅支持骁龙 8 Gen2 及以上 + H.264」）。
4. 任何一环失败（模型加载失败、NPU 报错、延迟超标）→ 静默回退原帧率，状态栏小图标提示，不 crash 不 ANR。

验收：骁龙 8 Gen2+ 真机，1080p H.264 30fps 片源开插帧后目视 60fps 流畅、音画同步不漂移；不支持机型上面板正确显示不可用原因；拔掉 QNN 库后 App 一切功能正常（仅插帧禁用）。

### M4 — 档位调度 + 保护逻辑 + 打磨（预计 15%）
任务：
1. 三档模式（EnhancementManager 状态机）：
   - **画质优先**：超分开（按内容类型默认动漫/实拍）、插帧关
   - **流畅优先**：插帧开（可用时）、超分关
   - **均衡**：Anime4K Mode A（最轻档）+ 插帧开；不可用组合自动取最近可行档
2. GuardMonitor（参考 D7 思路自研）：
   - 热状态 ≥ THERMAL_STATUS_SEVERE → 先关插帧，仍严重 → 关超分，并通知用户
   - 电量 < 15% 或省电模式 → 默认全关，用户可手动强开
   - 连续 5s 丢帧率 > 10% → 降一档并记录日志
3. 性能 HUD（调试开关）：实时 fps、处理延迟、当前档位、降级原因。
4. 设置记忆：按视频类型（动漫/实拍，用户手动标记）记忆上次档位。

验收：开发者选项模拟热节流后 10s 内完成自动降级；三档切换互斥逻辑正确；冷启动到可播放 ≤ 2s。

---

## 5. 能力检测与降级状态机

```
检测顺序（播放开始时执行一次，换片源重跑）：
QNN 库存在? ──否──► 插帧不可用（原因:运行时缺失）
骁龙白名单? ──否──► 插帧不可用（原因:设备不支持）
H.264 且 ≤1080p? ──否──► 插帧不可用（原因:片源不支持）
GLES ≥ 3.0? ──否──► 超分不可用（极端老设备，直通播放）
全部通过 ──► 按用户档位启用，GuardMonitor 持续监护
```

降级只降不升（同一次播放内），避免档位震荡；用户手动切换可重置。

---

## 6. UI 规范

| 页面/组件 | 内容 | 异常/空状态 |
|---|---|---|
| 文件列表（沿用上游） | 品牌化皮肤 | 无存储权限→引导授权页 |
| 播放器（改造） | 原有手势/控制条 + 右上「增强」按钮 + 状态小图标（SR/MEMC 生效中） | 播放失败沿用上游提示 |
| 增强面板（新增，底部弹窗） | 三档模式单选 + 超分/插帧明细区 + 每项不可用原因文案 | 全不可用→显示「当前设备/片源不支持增强，正常播放不受影响」 |
| 设置页（扩展） | 增强设置组：默认档位、省电策略、性能 HUD（调试） | — |
| 性能 HUD（新增浮层） | fps / 延迟 / 档位 / 降级原因 | 仅调试开关开启时可见 |

文案原则：不承诺"4K 级画质"等营销话术；不可用原因必须具体（设备/片源/运行时三类）。

---

## 7. 测试与性能预算

- 真机矩阵（最少）：骁龙 8 Gen3（NPU 全功能）、骁龙 7 系（仅超分）、天玑机型（仅超分，验证非高通路径）。
- 每里程碑回归：播放/seek/字幕/音画同步 + 上游功能不回退。
- 指标：丢帧率（mpv `frame-drop-count` 属性）、端到端延迟（HUD）、机身温度趋势、连续播放 30min 稳定性。
- ⚠️ 上游宣称数据（ANVIL 28.4ms、GSR 满帧等）仅作目标参考，**验收一律以本项目真机实测为准**；实测不达标先降输入分辨率，不改算法。

---

## 8. 许可与合规（发布前硬性检查）

1. 逐仓库核对 LICENSE 并写入 THIRD_PARTY.md；若 mpv 构建含 GPL 组件，整个 App 按 GPL 义务开源。
2. QNN SDK 再分发条款未确认前，**不得把 QNN 库打进公开分发的 APK**（M3 的外置加载方案即为此设计）。
3. 保留所有上游版权声明；修改过的上游文件标注修改说明。

---

## 9. 风险登记

| 风险 | 等级 | 对策 |
|---|---|---|
| ANVIL 移植复杂度高（native + QNN） | 高 | M3 独立里程碑，失败不阻塞 M2/M4 发布；可先只发超分版 |
| QNN 再分发许可 | 高 | 外置加载 + 发布前人工确认 |
| D5 项目许可不明 | 中 | 移植前确认，不兼容则只参考论文思路重写整合层（算法仍用其开源模型权重前需确认权重许可） |
| 中端 GPU 超分发热 | 中 | GuardMonitor 强制降级 |
| 上游性能数据不实 | 中 | 真机验收制 |

---

## 10. Codex 禁止事项

- 禁止引入第 2 节清单之外的任何第三方依赖/模型/shader。
- 禁止修改 mpv/ffmpeg C 源码来实现功能开关（一律走属性接口）。
- 禁止自研超分/插帧/运动估计算法。
- 禁止在代码中硬编码任何密钥、SDK 下载地址凭据。
- 禁止把 QNN 运行时库提交进 git。
- 禁止跳过里程碑验收进入下一阶段；禁止一次提交跨多个里程碑的混合改动。
- 日志不得输出用户文件完整路径以外的隐私信息；崩溃日志脱敏。
