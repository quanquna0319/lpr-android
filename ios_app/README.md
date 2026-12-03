# iOS（Flutter）移植说明

## 当前状态

- Android 原工程（Kotlin + Compose）保留在 `app/`，其 APK 构建流 `.github/workflows/build-apk.yml` 不受影响。
- 新增 `ios_app/` 为 Flutter iOS 工程，Bundle ID `com.lpr.fieldconfig.ios`，版本 `1.1.4+6`。
- `.github/workflows/build-ios-unsigned.yml` 在 macOS runner 上执行 `flutter analyze`、`flutter test`、`flutter build ipa --no-codesign`，并上传未签名 IPA 作为 Actions artifact。
- `.github/workflows/build-ios-adhoc.yml` 是签名版模板，手动触发；需要 5 个 GitHub Actions Secrets（见 `deliverables/ios/README.md`），配置后可产出可安装的 Ad Hoc IPA。
- 未签名 IPA **不能安装到 iPhone**。要 Ad Hoc 安装，需要 Apple Developer Program 账号、App ID、Distribution 证书、Ad Hoc 描述文件与设备 UDID。

## 已移植模块

- `lib/domain/`：模型与校验规则，与 Android `domain/Models.kt`、`Validation.kt` 对齐。
- `lib/data/protocol/`：私有 BUS 登录摘要 `vz_hash.dart`（已通过 Android 向量 `hO1KrrBNUZd/JLs0TnfP6ddT1Ic=`）、`/login.php` AES-CTR 编码器 `vz_login_encoder.dart`（已通过两组官方向量）、硬件信息与网段发现解析器。
- `lib/data/net/`：设备 HTTP 客户端，含内网主机守卫、cookie 会话、网络读写回读确认、固件读取、重启、AVS JSON 与登录。
- `lib/data/secure_credential_store.dart`：iOS Keychain 凭据存储；密码只以解密态在内存中短暂存在，不写入 SQLite。
- `lib/data/database.dart`：SQLite 五张表，对齐 Android Room schema。
- `lib/data/csv_codec.dart`：RFC4180 CSV、BOM、公式注入防护、白名单导入导出。
- `lib/ui/app.dart`：设备、白名单、规则、记录、内网发现等界面骨架。

## 构建与验证

```bash
cd ios_app
flutter pub get
flutter analyze
flutter test
# 仅在 macOS + Xcode 环境：
flutter build ipa --no-codesign
```

## 尚未完成

- 完整 13 屏 UI 与全部业务流程尚未移植；当前工程包含可编译的协议、数据层与应用骨架。
- RTSP 实时预览在 iOS 上不可用（Android 用 Media3 ExoPlayer），需改用设备网页回退。
- 远程记录查询协议未被证实，继续只支持本地 CSV + 设备网页。
- 私有 BUS 白名单通道尚未在 iOS 端落地，当前只实现 HTTP 通道；需真机验证。
- 需要真机验证：固件网页通道、能力探测结果、Keychain 解锁流程。
