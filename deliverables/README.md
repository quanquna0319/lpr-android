# 一体机配置工具 · Android

从 Windows LPR 配置工具提取业务流程与已验证设备接口实现的 Android 现场配置客户端。应用不运行 Windows DLL，直接通过设备的 HTTP/JSON 接口完成已确认操作；未确认或型号不支持的功能明确回退到设备网页。

## 已实现范围

- 设备台账：手动添加/编辑/删除、搜索、连接检测、固件读取、凭据加密保存、已确认能力的远程重启。
- 网络参数：读取、校验、本地草稿、直接写入、修改 IP 前确认。
- 视频/OSD：源工具选项、范围校验、本地草稿；接口响应可确认时直接写入，否则网页完成。
- 车牌记录：本地浏览、CSV 导入/导出、筛选与详情。
- 白名单：本地增删改、车牌/时间校验、源工具兼容 CSV 导入导出；通过已复原的私有 BUS 协议读取、逐条写入、删除并回读确认相机白名单。网页 `dbopr.php` 为首选通道，超时后 30 秒内直接回退 BUS；BUS 响应 `id` 不一致不判失败，登录挑战兼容数字 `active_id` 与无挑战设备；1.1.3 起按 VZ_C 9.1.3 新固件自动识别顶层 `cmd`/`operator_type` 帧与旧 `module`/`body` 帧，鉴权用 `HMAC-SHA1(encrypt_key, signature)` 并可回退老式 HMAC20。真实相机能力在实测成功前保持“未知”。
- 规则：本地规则草稿、触发间隔/方向/车牌宽度校验。
- 更多：配置 JSON 导入导出、设备网页、主题设置、演示数据、关于与限制。
- Material 3 深浅色、系统返回、edge-to-edge 布局、48 dp 触控目标。

## 下载与 GitHub 自动构建

- GitHub Release（含 APK/源码/校验和）：https://github.com/quanquna0319/lpr-android/releases/tag/v1.1.0
- 源码仓库：https://github.com/quanquna0319/lpr-android
- GitHub Actions：每次推送到 main 自动构建并上传 APK artifact；工作流见 `.github/workflows/build-apk.yml`。
- 当前构建：1.1.3（versionCode 5），按 VZ_C 9.1.3 新固件重做白名单 BUS/网页协议兼容（AUTO 双帧识别、HMAC-SHA1 鉴权、HTTP 200 空 body 不再误判为成功）。

### 1.1.3 文件

APK 不提交进仓库，见 [Release v1.1.3](https://github.com/quanquna0319/lpr-android/releases/tag/v1.1.3) 与本目录 `SHA256SUMS.txt`。

| 文件 | 说明 |
|---|---|
| `lpr-android-1.1.3-debug.apk` | Debug 构建，applicationId `com.lpr.fieldconfig.debug`，可直接侧载 |

### 1.1.2 文件

APK 不提交进仓库，见 [Release v1.1.2](https://github.com/quanquna0319/lpr-android/releases/tag/v1.1.2) 与本目录 `SHA256SUMS.txt`。

| 文件 | 说明 |
|---|---|
| `一体机配置工具-Android-1.1.2-debug.apk` | Debug 构建，applicationId `com.lpr.fieldconfig.debug`，可直接侧载 |
| `lpr-android-1.1.2-debug.apk` | 同一文件的 ASCII 文件名副本 |

### 1.1.1 文件

APK 二进制通过 [Release v1.1.1](https://github.com/quanquna0319/lpr-android/releases/tag/v1.1.1) 附件与现场直发提供，不提交进仓库；本目录的 `SHA256SUMS.txt` 记录校验值。Release 上的附件名为 ASCII 形式（`lpr-android-1.1.1-debug.apk`），与下表 `一体机配置工具-Android-1.1.1-debug.apk` 内容一致。

| 文件 | 说明 |
|---|---|
| `一体机配置工具-Android-1.1.1-debug.apk` | Debug 构建，applicationId `com.lpr.fieldconfig.debug`，可直接侧载 |
| `一体机配置工具-Android-1.1.1.apk` | Release 构建（仍为 debug 证书签名），applicationId `com.lpr.fieldconfig` |
| `lpr-android-1.1.1-debug.apk` | 上表 Debug 包的 ASCII 名副本 |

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

- 未实现自动发现：源码仅证明 UDP 组播地址/端口，探测报文内容尚未确认。
- 已实现白名单所需的 TCP_BUS_REQUEST 子集；实时推送、云平台/PDNS、ETC、高级 PTZ 与其他未复原 BUS 命令仍未实现。
- 车牌远程查询端点尚未完全确认，因此先提供本地 CSV 与设备网页入口。
- 直接写入只有收到明确成功或回读一致才显示“设备已确认”；HTTP 200 但无确认时显示“请求已发送，待设备确认”。白名单写入后必须回读一致才标记“已同步”。
- 独立回环 mock 与 DLL 反汇编已确认 `replace_white_list` 是完整列表替换。单条写入会先读取相机列表并合并修改；“以本地列表完整替换”需单独确认。写入后均回读验证，真实相机兼容性仍需现场实测。
- 白名单同步会串行化本机编辑与相机操作；同步期间锁定本机修改。凭据不会写入日志，带凭据的 HTTP 登录默认仅允许用于本机/局域网设备地址。
- 更改设备 IP 后原地址可能失效，请通过新地址重新检测。

详见 [实现规格](specs/ANDROID_SPEC.md) 与 [协议证据](specs/PROTOCOL_NOTES.md)。
