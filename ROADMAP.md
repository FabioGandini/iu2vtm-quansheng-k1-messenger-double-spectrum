# UV-K10 Pro 固件与配套 App 演进路线图（Roadmap）

本文档记录 `uv-k10-pro-firmware-custom` 固件及配套客户端（iOS `uvk10bleplus` / `uvk10blepro`、Android `android/`、Web Flasher）的中长期功能规划与架构设计，重点覆盖 **Si4732 功能优化**、**外部 Flash 小程序深度联动**、**跨端数据互通与离线增强** 以及 **远期探索方向**。

---

## 当前基线（v1.3.1）

- **固件核心**：基于 F4HWN K10 移植，支持外部 4 MiB Flash（`PY25Q32`）64 个小程序槽位、4 槽位固件 OTA、实时 RAM 调频（`0x07D0`）、卫星页面下发（`0x07D4`）、IMA-ADPCM 蓝牙实时音频流（`0x07E0`/`0x07E6`）及 15 ms BLE 加速 Hook（`0x07E4`）。
- **Si4732 蓝牙遥控（v1.3.1 新增）**：非阻塞协议 `0x07D6` → `0x07D7`，支持 FM / AM / LSB / USB（含外部 Flash `0x0A0000` SSB 补丁加载与电源组缓存）、频率/BFO/带宽/AGC/音量控制、实时 RSSI/SNR 轮询、关闭恢复 BK4819 以及蓝牙音频流联动；iOS Plus 已在电台页集成「UV 双段 / Si4732 短波」可切换标签页。
- **离线地图与轨迹**：iOS 三端（`UVK10BLE` / `uvk10bleplus` / `uvk10blepro`）已具备离线 OSM 瓦片缓存、卫星/混合图层、APRS 轨迹绘制与 GPX 导出。

---

## 一、Si4732 功能优化（近中期）

### 1. 固件与协议层优化（`App/app/k10_proto.c`、`App/driver/si4732.c`、`App/app/k10_audio.c`）
- **SSB 顺滑微调与防爆音**：
  - 当仅修改 `bfo_hz`、`bw`、`agc_atten` 或 `volume` 而中心频率未变时，跳过整频 `SI4732_SetFreq()` 重调，仅下发对应属性指令，消除滑动微调时的音频卡顿与爆音。
  - 增加 **AVC 最大增益** 与 **SSB Soft Mute（软静噪阈值/衰减）** 控制位，减少弱信号底噪刺耳感。
- **硬件自动搜台（Seek）与波段快速扫描**：
  - 扩展 `0x07D6` 操作码（如 `op = 3` Seek Up / Down，支持 FM/AM 硬件自动停台），免去手动逐格扫台。
  - 新增批量步进 RSQ 扫描接口（单次请求返回一段频率的 RSSI 数组），显著降低 BLE 往返开销，为 App 绘制短波简易频谱提供数据源。
- **FM RDS 解码回传**：
  - 在 FM 模式下轮询 Si4732 RDS FIFO，回传电台名（PS）、节目类型（PTY）与电台文本（RT）。
- **音频路由与机身屏幕联动**：
  - 支持静音机身功放（仅通过 PB1 → BLE 音频流回传手机），避免手机与电台同时出声产生延迟回声。
  - 当 BLE 遥控激活 Si4732 时，在电台主屏展示当前模式/频率/信号提示，并允许按机身上 `EXIT` 键本地强制退出并恢复 BK4819 接收。

### 2. App 端体验优化（iOS Plus/Pro & Android）
- **飞梭/滚轮微调与指令节流**：针对 SSB 场景增加 10 Hz / 25 Hz / 50 Hz / 100 Hz 顺滑调谐飞梭，配合 80–120 ms 节流合并发送，避免快速滑动导致蓝牙队列积压。
- **短波/FM 收藏夹与广播表联动**：
  - 支持自定义短波/业余频点收藏（保存频率、模式、带宽、BFO、名称）。
  - 支持导入离线短波广播表（如 EiBi CSV），按当前 UTC 时间自动筛选正在播音的台站并一键调谐。
- **简易短波频段扫描图**：选定波段（如 40m / 20m / 49m），按步进采集 RSSI 绘制信号柱状图，点击信号峰直接跳转收听。
- **多端对齐**：将 `Si4732RemoteView` 及 `0x07D6`/`0x07D7` 协议同步移植到 `uvk10blepro`（iOS）与 `android/` 客户端。

---

## 二、App 与外部 Flash 小程序深度联动（中期）

### 1. 外部 Flash 分区与安全边界
K10 固件已在 4 MiB 外部 Flash 的高 2 MiB 划出独立小程序区（`App/apps/app_overlay.h`）：
- **地址范围**：`0x200000`–`0x27FFFF`（64 个槽位 × 8 KiB = 512 KiB）。
- **单槽位布局**：
  - `0x000–0x03F`（64 B）：`app_header_t`（`FAP1` 魔数、`code_size`、`code_crc32`、`name`、`version`、`required_caps`、`asset_size`、`asset_crc`）。
  - `0x040–0x05F`（32 B）：本槽位独立配置与归属名称（擦除更新时可设置 `preserve_config = true` 自动保留）。
  - `0x100–0xFFF`（最多 3,840 B）：资源与配置代理区（`assets`，受 `asset_crc` 保护）。
  - `0x1000–0x1FFF`（最多 4 KiB）：原生机器码。
- **硬性安全边界**：
  - 所有槽位接口在固件内强制限定 `slot < 64`、`offset + len <= 0x2000`，物理上绝对不触碰内部 Flash（`0x08000000`）、射频校准区（`0x020000`）、SSB 补丁区（`0x0A0000`）、4 槽位固件区（`0x160000–0x1DFFFF`）和原厂设备信息区（`0x1FF000`）。
  - 写入与擦除强制校验握手会话 `Timestamp`（防误写/重放）；启动前由 `APP_LaunchOverlay()` 做 `APP_FLAG_COMMITTED` + `code_crc32` + `asset_crc` + `link_vma` 校验，即使传输中断也绝不会导致主固件变砖。

### 2. 常用小程序配置（`APRSEdit` / `SatSet` 等）直接读写同步
- **目标配置块**：
  - `APRS TX`（`App/apps/aprs_profile.h`）：117 B，魔数 `"APC7"`（呼号、SSID、路径含 ARISS、图标、固定经纬度、备注）。
  - `Sat`（`App/apps/sat_profile.h`）：16 B，偏移 `28`，魔数 `"SAT1"`（下行中心频率、最大仰角、轨道高度、倍速、间隔、发射功率、音调电平）。
- **推荐协议方案**：固件新增轻量配置代理指令（如 `0x07D8` → `0x07D9`），支持按「小程序名 + 魔数」读写配置块，写入时直接复用 `app_overlay.c` 现有的 `app_cfg_commit()`（清缓存 → 读出整 4 KiB 头扇区 → 更新配置并重算 `asset_crc` → 原子写回）。
- **App 侧体验**：在 APRS 设置页与卫星设置页增加「同步到机内小程序 / 从机内读取」按钮，彻底替代机身小键盘繁琐输入。

### 3. 通过 BLE 无线管理与更新单个 `.app` 小程序
- **固件改动**：在 `App/app/uart.c` 的 `k10_stock_id()` 白名单中放行已实现的 5 条槽位管理指令：
  - `0x0730`（`APP_SlotInfo`）、`0x0732`（`APP_SlotErase`）、`0x0734`（`APP_SlotWrite`）、`0x0736`（`APP_ValidateSlot`）、`0x0760`（`APP_SlotRead`）。
- **传输效率**：单个 `.app` 仅 1.7–7.8 KiB（约 15–65 包），常规 BLE 约 2–4 秒、开启 15 ms Hook 后不到 1.5 秒即可完成单程序更新。
- **App 侧小程序管理器**：
  - 扫描 0–63 槽位展示已安装列表、版本号与兼容状态；
  - 拉取官方 Release 的 `manifest.json` 自动检测可更新项，支持一键更新（`flags = 0` 自动保留原配置）、卸载、槽位备份与排序；
  - 默认仅允许官方带 SHA-256 校验的源；若导入本地第三方 `.app` 文件，弹出原生代码信任风险提示。

---

## 三、跨端数据互通与离线增强（中长期）

### 1. 统一 iOS / Android / Web Flasher 信道 CSV 规范
- **CHIRP 兼容核心列**（与桌面端 CHIRP 双向互通）：
  `Location, Name, Frequency, Duplex, Offset, Tone, rToneFreq, cToneFreq, DtcsCode, DtcsPolarity, Mode, TStep, Power, Skip, Comment`
- **K10 扩展尾列**（缺失时自动填充默认值，保证向下兼容）：
  `Bandwidth, ScanList, Compander, Scramble, BusyLock, TxLock`
- **编码与格式约定**：UTF-8（兼容 BOM 防 Excel 中文乱码），频率统一 5 位小数 MHz。

### 2. 统一 `.k10bak` 一键迁移备份格式
定义三端通用的版本化 JSON 迁移包（`.k10bak`），实现 iOS / Android / Web Flasher 之间一键迁移：
- `schemaVersion`、`createdAt`、`sourceApp`、`radio`（机型与固件版本）；
- `calibration`：`0x020000` 4 KiB 校准区 Base64 + SHA-256（**导入时默认只读不勾选**，仅在同机灾难恢复并二次确认后允许写回）；
- `channels`（结构化信道表）、`settings`（F4HWN 设置）、`overlayConfigs`（`APRSEdit` / `SatSet` 等小程序配置）。

### 3. 离线地图与轨迹导出增强
- **补齐 KML / KMZ 导出（iOS + Android）**：除现有 GPX 轨迹外，支持导出适配 Google Earth / 奥维互动地图的 KML 文件（含 `<LineString>` 轨迹线 + 按呼号分组的 `<Placemark>` 信标气泡，附带时间戳、海拔、距离与备注）。
- **离线瓦片缓存增强**：
  - 在地图页增加「区域框选预下载」工具：支持按当前视野或指定半径（如 20 km / 50 km）与缩放级别（如 `z10–z15`）后台限速批量缓存，实时显示磁盘占用与一键清理。
- **Android 端对齐**：基于 `osmdroid` 原生 SQLite 离线瓦片库，将 iOS 端的离线地图缓存管理、APRS 轨迹绘制、快捷消息与 GPX/KML 导出完整同步到 `android/` 客户端。

---

## 四、远期计划（长期探索）

1. **短波 / UV 蓝牙数字模式解码（借助手机算力）**：
   - 基于已打通的 `0x07E0`/`0x07E6` 8 kHz IMA-ADPCM 实时音频流，配合 Si4732 SSB 接收，在手机端探索轻量级数字模式解码（如 **CW 莫尔斯电码**、**RTTY**、**WEFAX 气象传真**、**短波 SSTV**，以及 **FT8 / JS8Call 接收监听**），实现「手持机 + 手机」极简便携短波数字通联。
2. **野外应急与团队协同增强**：
   - 离线 APRS 战术标绘（自定义集合点、中继点、危险点 Object 广播与共享）；
   - 「通联场景包」一键下发：将某个活动/地区的中继信道表 + APRS 频点路径 + 离线地图打包，队员扫码或接收文件即可一键同步到电台。
3. **跨端自动化测试与发布流水线**：
   - 建立固件串口/BLE 协议仿真测试脚本，在 CI 中自动校验 `0x07D0` / `0x07D6` / `0x073x` / `0x07D8` 帧编解码一致性；
   - 推动 iOS / Android 共享一份 JSON 协议测试向量（Test Vectors），降低双端维护成本。

---

## 五、推荐里程碑节奏

| 阶段 | 目标版本 | 核心交付 |
| :--- | :--- | :--- |
| **Phase 1** | `v1.3.2` | Si4732 体验打磨（仅改 BFO/BW 不重调防爆音、机身静音路由、收藏夹/滚轮微调、同步至 `uvk10blepro` 与 Android） |
| **Phase 2** | `v1.4.0` | 固件放行 `0x0730..0x0736/0x0760` + 新增 `0x07D8`；App 上线「BLE 小程序管理器」与「APRSEdit / SatSet 一键同步」 |
| **Phase 3** | `v1.4.x` | 统一三端 CSV + `.k10bak` 迁移包；补齐 KML 导出、离线区域预下载及 Android 地图功能对齐 |
| **Phase 4** | `v1.5.0+` | Si4732 自动搜台/频段扫描/RDS；手机端短波数字模式解码（CW / WEFAX / FT8 RX）探索 |
