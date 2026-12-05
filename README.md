# 一体机配置工具 · Android

从 Windows LPR 配置工具提取业务流程与已验证设备接口实现的 Android 现场配置客户端。应用不运行 Windows DLL，直接通过设备的 HTTP/JSON 接口完成已确认操作；未确认或型号不支持的功能明确回退到设备网页。

## 已实现范围

- 设备台账：手动添加/编辑/删除、搜索、连接检测、固件读取、凭据加密保存、已确认能力的远程重启。设备编辑框提供「探测 BUS 端口」按钮，通过 start_login 协议指纹自动发现并回填相机私有 BUS 端口（默认 8131），只发握手、不发写命令；设备详情页的「检测设备能力」也纳入 BUS 指纹。
- 局域网搜索：设备页右上角“搜索局域网相机”；扫描本机 /24 的 HTTP 指纹并被动监听已知组播线索，候选勾选后加入台账。不发送未确认的组播探测报文。
- 网络参数：读取、校验、本地草稿、直接写入、修改 IP 前确认。
- 视频/OSD：源工具选项、范围校验、本地草稿；接口响应可确认时直接写入，否则网页完成。
- 车牌记录：本地浏览、CSV 导入/导出、筛选与详情。
- 白名单：本地增删改、车牌/时间校验、源工具兼容 CSV 导入导出；新增/编辑时可**滑动选择有效期**（1–365 天滑杆 + 快捷档位，实时显示到期日期，日期框可手动精确填写、双向同步），列表带到期状态标识（长期有效 / 有效·还剩 N 天 / 即将到期 / 已过期标红），车牌记录详情会提示是否命中白名单；通过已复原的私有 BUS 协议读取、逐条写入、删除并回读确认相机白名单。删除本机记录与删除相机白名单是两个独立操作；「仅删除相机」成功后本机记录保留并标记为「待写入相机」。真实相机能力在实测成功前保持“未知”。
- 规则：本地规则草稿、触发间隔/方向/车牌宽度校验。
- 设置：配置 JSON 导入导出、设备网页、主题设置、演示数据、关于与隐私安全。
- Material 3 深浅色、统一圆角与容器色阶、系统返回、edge-to-edge 布局、48 dp 触控目标。

## 下载与 GitHub 自动构建

- GitHub Release（含 APK/源码/校验和）：https://github.com/quanquna0319/lpr-android/releases/tag/v1.1.8
- 1.1.8 BUS 端口探测（2026-12-05）：设备编辑框新增 BUS 端口探测按钮与设备能力检测纳入 BUS 指纹。详见 [CHANGELOG.md](CHANGELOG.md)。
- 源码仓库：https://github.com/quanquna0319/lpr-android
- GitHub Actions：每次推送到 main 自动构建并上传 APK artifact；工作流见 `.github/workflows/build-apk.yml`。
- 1.1.7 设置页精简与状态栏沉浸修复（2026-12-04）：见 [Release v1.1.7](https://github.com/quanquna0319/lpr-android/releases/tag/v1.1.7)，含 `lpr-android-1.1.7-release.apk`、`lpr-android-1.1.7-debug.apk` 及校验和。本次要点为设置页精简与状态栏沉浸修复：「更多」改为「设置」并换齿轮图标；状态栏沉浸修复，应用背景延伸至状态栏之下、图标明暗跟随应用主题；设置页删除「能力与边界」及其后全部说明内容。详见 [CHANGELOG.md](CHANGELOG.md)。
- 1.1.6 Hyper 新拟态 UI 改版（2026-12-04）：见 [Release v1.1.6](https://github.com/quanquna0319/lpr-android/releases/tag/v1.1.6)，含 `lpr-android-1.1.6-release.apk`、`lpr-android-1.1.6-debug.apk` 及校验和。本次要点为按 hyper-neumorphic 设计系统（HyperOS + 新拟态 + 玻璃态）改版 UI：浮雕卡片、Mesh 光斑背景与玻璃底栏、无涟漪缩放按压 + 触觉反馈、输入框凹陷风；纯视觉改版，业务逻辑与同步行为不变。详见 [CHANGELOG.md](CHANGELOG.md)。
- 1.1.5 白名单滑动到期与 UI 改版（2026-12-04）：见 [Release v1.1.5](https://github.com/quanquna0319/lpr-android/releases/tag/v1.1.5)，含 `lpr-android-1.1.5-release.apk`、`lpr-android-1.1.5-debug.apk` 及校验和。本次要点为白名单滑动选到期与 UI 改版：滑动选择到期时间、列表到期状态标识、车牌记录详情白名单命中提示，以及全应用圆角/容器色/排版的主题层统一。详见 [CHANGELOG.md](CHANGELOG.md)。
- 1.1.4 行为修复版（删除白名单改为「仅删除相机」）：见 [Release v1.1.4](https://github.com/quanquna0319/lpr-android/releases/tag/v1.1.4)，含 `lpr-android-1.1.4-release.apk`、`lpr-android-1.1.4-debug.apk` 及校验和。本次把原「同时删除相机」改为「仅删除相机」：只删除相机侧白名单并回读确认，**本机记录保留**并标为「待写入相机」，不再误删本地数据；同步服务、界面文案与验证说明均已更新。
- 1.1.3 现场修复版（VZ_C 9.1.3 新固件白名单协议）见 [Release v1.1.3](https://github.com/quanquna0319/lpr-android/releases/tag/v1.1.3)：`lpr-android-1.1.3-debug.apk`。本次按用户提供的正确型号固件 `VZ_C_9.1.3.2021111502.bin` 重新取证：白名单 BUS 顶层帧（无 `module`/`body`）、`start_login` 下发的 `signature` 用 `HMAC-SHA1(key=encrypt_key, message=signature)` 鉴权、`/dbopr.php` 失败时返回 HTTP 200 空 body。客户端新增 NEW/LEGACY 双帧自动识别，默认 AUTO，写操作在协议被明确拒绝前不重复下发。
- 1.1.2 现场修复版（BUS 登录挑战兼容）见 [Release v1.1.2](https://github.com/quanquna0319/lpr-android/releases/tag/v1.1.2)：`lpr-android-1.1.2-debug.apk`（SHA-256 `c861fa35…`）。
- 1.1.1 现场修复版（含白名单传输兼容修复）见 [Release v1.1.1](https://github.com/quanquna0319/lpr-android/releases/tag/v1.1.1)：`lpr-android-1.1.1-debug.apk`（侧载用 Debug 包，SHA-256 `cc41652c…`，与 `一体机配置工具-Android-1.1.1-debug.apk` 同一文件）。APK 二进制不提交进仓库，校验值见 `deliverables/SHA256SUMS.txt`。

## 构建

要求：JDK 17、Android SDK Platform 35、Build Tools 35.0.0。Gradle Wrapper 会下载 Gradle 8.11.1。

```bash
./gradlew testDebugUnitTest lintDebug assembleDebug
```

APK 输出：`app/build/outputs/apk/debug/app-debug.apk`。

Release 构建为便于本机交付，默认使用 Android debug keystore 签名；正式分发前必须替换为私有发布密钥：

```bash
./gradlew assembleRelease
```

Release APK 输出：`app/build/outputs/apk/release/app-release.apk`。调试包与 Release 包使用不同 applicationId（`com.lpr.fieldconfig.debug` / `com.lpr.fieldconfig`），可在同一设备上并存。

## 安装

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

最低 Android 8.0（API 26）。应用只请求网络状态相关权限；文件导入导出使用系统 SAF，不申请全局存储权限。

## 重要边界

- 未实现原厂自动发现：源码仅证明 UDP 组播地址 `228.5.6.1` / `228.5.6.2`、端口 `22100`，探测报文内容尚未确认。相机固件进一步证明固件内部存在硬件信息组播实现，但报文字段仍未复原。现用局域网 HTTP 指纹扫描确认设备，被动组播监听仅作线索，绝不发送伪造探测报文。
- 白名单写入优先使用固件中已确认的网页 `dbopr.php` 命令，失败时回退到私有 BUS；两种方式均回读验证后才显示已同步。网页通道无响应时同一地址 30 秒内直接走 BUS，不再重复等待超时；BUS 响应 `id` 与请求不一致不判失败（部分固件回填自身序列号），拒绝时错误信息会同时给出请求 id 与响应 id。1.1.3 起按 VZ_C 9.1.3 固件取证结果，BUS 同时支持新固件顶层 `cmd`/`operator_type` 帧与旧固件的 `module`/`body` 帧（默认自动识别）；登录鉴权使用 `HMAC-SHA1(key=固件下发的 encrypt_key, message=signature)`，并能回退到老式 HMAC20 登录。`/dbopr.php` 返回 HTTP 200 空 body 时不误判为成功，直接切换 BUS。
- 已实现白名单所需的 TCP_BUS_REQUEST 子集；实时推送、云平台/PDNS、ETC、高级 PTZ 与其他未复原 BUS 命令仍未实现。
- 车牌远程查询端点尚未完全确认，因此先提供本地 CSV 与设备网页入口。
- 直接写入只有收到明确成功或回读一致才显示“设备已确认”；HTTP 200 但无确认时显示“请求已发送，待设备确认”。白名单写入后必须回读一致才标记“已同步”。
- 独立回环 mock 与 DLL 反汇编已确认 `replace_white_list` 是完整列表替换。单条写入会先读取相机列表并合并修改；“以本地列表完整替换”需单独确认。写入后均回读验证，真实相机兼容性仍需现场实测。
- 白名单同步会串行化本机编辑与相机操作；同步期间锁定本机修改。凭据不会写入日志，带凭据的 HTTP 登录默认仅允许用于本机/局域网设备地址。
- 更改设备 IP 后原地址可能失效，请通过新地址重新检测。

详见 [实现规格](specs/ANDROID_SPEC.md) 与 [协议证据](specs/PROTOCOL_NOTES.md)。
