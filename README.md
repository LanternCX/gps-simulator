# GPS Simulator

面向 Android（Kotlin + Jetpack Compose Material 3，minSdk 26，compileSdk/targetSdk 35，兼容 Android 16 真机）的定位模拟与 GPX 轨迹回放应用，单 APK 同时内置可选的 LSPosed / Vector 系统级定位模块。

## 功能概览

- **定位模拟**：osmdroid OSM 地图选点（首次加载瓦片需联网）、手动输入 WGS-84 经纬度/海拔/精度、一键粘贴坐标、本地收藏常用位置、开始/更新/停止模拟。
- **GPX 轨迹回放**：系统文件选择器导入标准 GPX 1.0/1.1（支持 `trk`/`rte`/`wpt`，自动忽略厂商扩展），本地持久化、地图轨迹预览、重命名/删除、0.5x–20x 倍速回放、暂停/继续、进度拖动、循环开关与到终点自动停止；空状态提供内置示例轨迹便于快速验证。
- **设置与自检**：实时（每秒刷新）展示 `system_server (android)` 与 `com.android.phone` 模块心跳状态、按包名多选 Wi-Fi/基站融合过滤目标（仅显示带桌面入口的应用及常见系统融合服务，如 GMS/小米 NLP/高通定位，并强制排除 `UID < 10000` 核心系统进程）、一键运行 `LocationManager` / `GnssStatus` / `NMEA` / 标志位 / 时钟连续性 / 可选 GMS Fused 自检。
- **按需前台服务**：仅在模拟运行时启动低优先级简洁通知，每约 1 秒推进运动学帧并续期 5 秒 TTL 心跳；停止、到终点或进程销毁时立即置为非活跃并恢复真实定位，无开机自启、无常驻后台。

## 安装与 LSPosed / Vector 激活

1. 安装 `app-debug.apk`（单 APK 同时包含主应用与 Xposed 模块）。
2. 在 **LSPosed / Vector** 管理器中启用 **GPS Simulator**，**仅需勾选以下两个系统作用域**：
   - **系统框架（`android`）**：位置分发、GNSS 卫星状态、NMEA 报文、原始测量抑制、Wi-Fi APEX 扫描/连接脱敏；
   - **电话服务（`com.android.phone`）**：按目标 UID 过滤基站信息查询（`PhoneInterfaceManager`）。
3. **不要勾选任何目标业务 App**（保持目标业务进程零注入）。
4. 重启设备后，打开应用进入「设置/自检」页确认 `android` 与 `com.android.phone` 状态为在线。

## 反检测架构与诚实强度边界

本工程严格禁止使用任何系统官方测试定位接口或开发者选项配置，并通过单测静态扫描强制守卫。

### 核心机制
- **目标 App 进程零注入**：不在业务 App 进程加载任何 Xposed/Zygisk 代码。
- **事件驱动控制面（空闲零轮询）**：导出只读 `ContentProvider`（`io.github.lantercx.gpssimulator.state`），仅放行 `SYSTEM_UID(1000)`、`PHONE_UID(1001)` 与自身 UID。系统模块通过签名权限（`io.github.lantercx.gpssimulator.permission.CONTROL`）保护的动态 `BroadcastReceiver` 接收 `WAKE` 广播，仅在模拟运行中或「设置/自检」页可见时短暂唤醒 1500ms 窗口按 250ms 拉取快照；空闲或 App 后台未模拟时完全挂起等待，**零 Provider 轮询、不主动拉起 App 进程**；Hook 热路径仅读内存快照（5 秒 TTL 过期自动 fail-open 恢复真实定位）。
- **系统层定位与 GNSS/NMEA 同源**：Hook `LocationProviderManager`（`onReportLocation`、`getLastLocation`、`getLastLocationUnsafe`）与 1Hz 调度器（按 `mMultiplexerLock` 同步）；通过 `GnssStatus.Builder` 合成多星座动态卫星；通过 `GnssNmeaProvider.onReportNmea(long)` + `GnssNative.readNmea(byte[], int)` 输出一致的 `$GPGGA`/`$GPRMC`/`$GPGSA`/`$GPGSV`；模拟期间抑制 `GnssMeasurementsProvider` 真实原始伪距下发。
- **按 UID 融合过滤**：通过 `SystemServiceManager.startServiceFromJar` 捕获 `com.android.wifi` APEX 类加载器，**当前仅拦截 `WifiManager` Java 路径**（`WifiServiceImpl.getScanResults` 返回 `null` 触发安全空列表、`getConnectionInfo` 脱敏 BSSID/SSID 保留连接字段），配合 `com.android.phone` 过滤 `PhoneInterfaceManager` 基站查询；严格禁止过滤 `UID < 10000` 核心系统进程。**已知缺口**：`WifiScanner` 异步批量扫描与 GMS 特权通道尚未覆盖。
- **Fail-Open 与 TTL 容错**：所有 Hook 均包裹 `try/catch(Throwable)` 异常放行；反射探测失败自动关闭对应子能力；心跳 TTL 5 秒过期自动恢复真实定位；无任何 `/vendor` 或持久化系统文件修改。

### 诚实强度分级与已知边界

| 目标类型 | 强度判断 | 说明与限制 |
| :--- | :--- | :--- |
| **普通 `LocationManager` App** | **高** | 零 mock 标志、多 Provider 与 GNSS/NMEA 同源、单调时钟连续。 |
| **App 内融合 SDK（高德/百度/腾讯/微信等）** | **中偏高（条件交付）** | 需同时激活 `android` + `com.android.phone` 并勾选目标 App 做 Wi-Fi/Cell 过滤；仍可能受 IP 归属、BLE 信标、IMU 物理一致性或“空指纹”风控统计影响。 |
| **GMS Fused / HyperOS 闭源融合定位** | **低至中（不承诺零拉回）** | App 直连 GMS 进程且 GMS/厂商存在 `WifiScanner`、CHRE 协处理器、高通 `lowi-server`/IZat、BLE、IMU 等旁路，无法承诺 100% 不拉回。 |
| **加固反作弊 / 银行 / 支付 / 强风控 App** | **不可承诺** | Play Integrity（STRONG）、TEE Key Attestation、Bootloader/Root/Zygisk 环境检测、IMU 物理校验及原始 `GnssMeasurements` 缺失均属于本层无法解决的硬边界。 |

## 构建与测试

```bash
./gradlew testDebugUnitTest lintDebug assembleDebug
```
