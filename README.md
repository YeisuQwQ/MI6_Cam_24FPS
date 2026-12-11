# MI6 Cam 24FPS

小米 6（`sagit` / MI_6）MIUI 14 定制相机 **5.4.000650.2** 的 LSPosed 模块：

- 录像 **24FPS**（这台机器的录像 UI 本来没有帧率入口）
- 专业视频 **1/24 秒快门**
- 修复专业模式 **ISO 只有几个固定值能调**的问题

## 测试环境

- 机型：Xiaomi MI 6（`sagit`）
- 系统：MIUI 14 / V14.0.13.0.TKACNXM / Android 13
- 相机：`com.android.camera` 5.4.000650.2
- 框架：Magisk + LSPosed（Zygisk）

## 安装

1. 安装 APK
2. LSPosed 启用模块，作用域勾选「相机」(com.android.camera)
3. 强制停止相机或重启

包名 `com.yeisu.cam24fps.mi6`。

## ISO 修复（本次重点）

这台机器专业模式的 ISO 盘上有 14 个档位，但其中一半是**死档位**——选了画面没反应：

```
0, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600
         ^^^^^^^^^^^^^^^^^^^^^^^^^  ^^^^^^^^^^^^^^^^  ^^^^^^^^^^
         设置后 SENSOR_SENSITIVITY 仍然是 100
```

实测证据（用探针读 `CaptureResult.SENSOR_SENSITIVITY`，即 HAL 实际生效的灵敏度）：

| 设置值 | 实际生效 |
|---|---|
| 125 | **100** |
| 250 | **100** |
| 320 | **100** |
| 500 | **100** |

也就是说 IMX386 在这台机器上**只接受 1 EV 整档**，细档（1/3 EV）会被内部回退到 100。

这些细档是相机原厂就带在列表里的（`ComponentManuallyISO` 有两套档位数组：
`array/e9` 7 档粗序列、`array/e_` 27 档 1/3EV 细序列，这台机走的是细序列），
并不是模块加的。

模块在 `reInit()` 之后把档位表过滤成真正有效的整档：

```
AUTO, 100, 200, 400, 800, 1600
```

这样盘上不会再出现「滑过去没反应」的位置。

## 录像 24FPS

这台机器的录像界面只有 720P / 1080P / 4K 三个选项，**没有帧率行**，
所以走 framework 层：hook `CaptureRequest.Builder.set()`，
把 `android.control.aeTargetFpsRange` 强制写成 `[24,24]`。

HAL 侧支持没问题：`aeAvailableTargetFpsRanges` 里本来就有 `[24,24]`，
各分辨率的 `minFrameDuration` 是 33.3ms，对 41.6ms 没有约束。

编码器帧率保持 30 不动（改它会触发 MPEG4Writer malformed，录像直接失败）。

### 实际帧率由「快门」决定

实测下来，这台相机在专业模式下**出帧率跟着快门走**，跟帧率选项无关：

| 快门 | ISO | 成片帧率 |
|---|---|---|
| 1/24 (41.67ms) | 自动 | **23.89 fps** |
| 1/30 (33.3ms) | 自动 | **29.85 fps** |
| 1/24 | 手动任意值 | 12.59 fps |

原因很直接：曝光时间不能短于一帧，1/24 正好等于 24fps 的帧间隔，所以出帧被钉在 24；
换成 1/30 就自然回到 30。**手动 ISO 会让帧率掉到约 12.5**（相机内部行为，模块关掉也一样，
猜测是手动增益时 sensor 的读出无法与曝光重叠）。

所以要 24fps 的"电影感"：快门 1/24 + ISO 自动。
要 30fps：快门 1/30 或更短 + ISO 自动。

帧率选项本身（UI 里的 24FPS/30FPS）依然会被写入
`pref_video_sub_fps_key`，并且会决定是否强制 AE 区间，但最终出帧仍以快门为准。

## 专业视频 1/24 快门

档位表从 `1/30` 直接跳到 `1/25`，没有 `1/24`。模块在 `mItems` 里按数值升序
插入 `41666666`（1/24 秒），并放行 `checkValueValid()`。

APK 里没有 "1/24" 的文案资源，所以给这项挂一个假资源 id `0x7F1FFFFF`，
hook `Resources` / **`MiuiResources`** 的 `getString`/`getText` 返回 "1/24"。

## 适配笔记（5.x 相机与 4.5 的差异）

1. **类名被 R8 混淆**，但方法名、字段名保留。定位靠日志字符串反查：

   | 日志字符串 | 混淆类 |
   |---|---|
   | `ComponentManuallyISO` | `a1.z0` |
   | `ComponentManuallyET` | `a1.s0` |
   | `ComponentConfigVideoSubFPS` | `a1.i0` |
   | `ComponentDataItem` 的类 | `com.android.camera.data.data.c` |

2. **`Item` 类的 4 参构造**是 `(iconRes, iconSelectedRes, displayNameRes, value)`，
   字段分别是 `a / d / h / n`。

3. **`getValueDisplayString(int, String)` 遍历的是原始档位数组**，不是 `mItems`。
   插进去的新值在这里找不到，会返回 `-1`，UI 拿去做 `getString(-1)` 会
   **直接崩溃**（`Resources$NotFoundException: String resource ID #0xffffffff`）。
   必须额外 hook 这个方法兜住。

4. **MIUI 的 `Resources` 实际是 `MiuiResources`**，它重写了 `getText`/`getString`，
   只 hook 父类 `Resources` 拦不住假资源 id，会崩。两个都要 hook。

## 开关

```
su -c 'setprop persist.cam24.mi6.enable 0'   # 总开关
su -c 'setprop persist.cam24.mi6.fps 0'      # 关掉 24fps 强制
su -c 'setprop persist.cam24.mi6.iso 0'      # 关掉 ISO 细档
su -c 'setprop persist.cam24.mi6.et 0'       # 关掉 1/24 快门
```

改完都要强制停止相机。

## 实测

| 项目 | 结果 |
|---|---|
| 720P/1080P/4K 录像 | 116 帧 / 4.857s = **23.88 fps** |
| 专业视频快门 | 显示 `1/24`，请求 `applyExposureTime: 41666666` |
| ISO | 125 档生效并正常显示 |

## 编译

需要 Android build-tools（aapt2 / d8 / zipalign / apksigner）、`android.jar`、
`de.robv.android.xposed:api:82`（compileOnly）、**JDK 17**（JDK 27 跑 d8 会 NPE）。

```bash
export BT=/path/to/build-tools
export ANDROID_JAR=/path/to/android.jar
curl -Lo api-82.jar https://maven.aliyun.com/repository/public/de/robv/android/xposed/api/82/api-82.jar
bash build.sh
```

## 免责

修改相机行为有风险，仅供个人折腾。模块只影响 `com.android.camera` 进程。

## License

GPL-3.0
