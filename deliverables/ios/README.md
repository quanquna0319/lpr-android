# iOS 未签名 IPA

- 文件：`lpr-fieldconfig-ios-unsigned-1.1.4.ipa`
- 校验和：见 `SHA256SUMS.txt`
- Bundle ID：`com.lpr.fieldconfig.ios`
- 版本：`1.1.4 (6)`
- 来源：GitHub Actions run https://github.com/quanquna0319/lpr-android/actions/runs/47195285807

## 重要限制

这是**未签名 IPA**，无法直接安装到 iPhone。要从 GitHub 产出可安装的 Ad Hoc IPA，需要：

1. Apple Developer Program 账号（$99/年）；
2. App ID：`com.lpr.fieldconfig.ios`；
3. Apple Distribution 证书与对应私钥（`.p12` + 密码）；
4. 每台目标 iPhone 的 UDID；
5. 包含这些 UDID 的 Ad Hoc 描述文件；
6. 把以上材料作为 GitHub Secrets 配置（不要把证书、密码或令牌发到聊天里）。

拿到材料后可把签名步骤接入 `.github/workflows/build-ios-unsigned.yml`，用 `flutter build ipa --export-options-plist` 导出签名包。
