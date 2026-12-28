# 比亚迪用车助手（BYD Companion）

非官方个人项目，包含**手机端**与**车机端**两个 Android 工程：

| 目录 | 包名 | 定位 |
|---|---|---|
| `BydChargeProbe/` | `com.bydcompanion.app` | 手机端：充电记账、云备份、车况与远程控制 |
| `BydCarTripSync/` | `com.bydcompanion.car` | 车机端：只读能耗库、生成并上传行程 JSON |

## 功能概览

### 手机端
- **充电通知记账**：基于系统充电通知自动记录充电起止、电量与充电量，无常驻保活、心跳或闹钟。
- **坚果云 WebDAV 备份**：充电记录与车机行程分别保存、各自备份，支持应用内配置账号与应用密码。
- **历史行程**：只来自车机上传的 `car_trips.json`，与充电记录不融合；两端显示统计起始日期。
- **车辆页**：实时车况（电量、油箱油量、纯电/燃油/综合续航、总/EV/HEV 里程）与俯视车身状态图（四轮胎压、四门逐门锁点、四窗逐窗色条、尾门与中央锁徽章）。
- **远程控制**：扫码 watch 通道经比亚迪云端下发，6 张卡片（锁车 / 解锁 / 寻车 / 车窗 / 后备箱 / 熄火）；车窗确认弹窗可切换「关车窗 / 车窗透气」，后备箱只动尾门不改四门锁。下发后本地记忆状态，并用来源徽章区分「本地状态 / 云端快照 / 未读取」。
- **网络反馈**：顶部进度条 + 应用内 Toast 提示，不使用状态栏通知。

### 车机端
- 开机自启一次，只读 MAXTRIQ 能耗数据库（`/storage/emulated/0/energydata/EC_database.db` 等路径），不修改车机数据。
- 规范化 JSON 指纹比对，仅在数据变化时 PUT 到坚果云 `BydCompanion/car_trips.json`。
- 设置页含「关于 / 版本号」卡，便于确认更新是否成功。

## 构建方式

- 需要 Android Studio、Gradle 8.11.1、JDK 11+；两个工程各自为独立的 Gradle 根项目。
- 版本号统一在各自 `gradle.properties` 的 `appVersionCode` / `appVersionName` 中维护。
- 发布签名：将 `bydchargelog-release.jks` 放在 `BydChargeProbe/` 目录下，并在各工程 `local.properties` 中写 `sign.password=<keystore 密码>`，或设置环境变量 `BYD_SIGN_PASS`。
- `local.properties`、`*.jks`、`wb_keys.json`、`build_release.bat` 均已被 `.gitignore` 排除，不会入库。
- `BydChargeProbe/app/src/main/assets/byd/wb_keys.json` 是扫码云控所需的白盒密钥物料，运行云控前需自行从官方 APK 提取并放入该路径；不影响工程正常编译。

## 说明

- 车况读取与远程控制依赖扫码授权通道，与官方手机 / 手表 App 单设备互斥。
- 云端控制通道不返回执行终态，界面如实显示「已下发」；锁车后会拉取车况复核四门 `*DoorLock`。
- 历史行程的统计起点取决于车机能耗库实际开始写入的时间，提车初期未写入的行程不会补录。
- 本项目仅用于个人学习与自用，与比亚迪官方无关。
