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

拿到材料后，在仓库 `Settings → Secrets and variables → Actions` 添加以下 Secrets，然后手动触发 `.github/workflows/build-ios-adhoc.yml`：

| Secret | 内容 |
| --- | --- |
| `IOS_CERTIFICATE_P12` | Apple Distribution 证书 `.p12` 文件的 base64 |
| `IOS_CERTIFICATE_PASSWORD` | `.p12` 导入密码 |
| `IOS_PROVISIONING_PROFILE` | Ad Hoc 描述文件 `.mobileprovision` 的 base64 |
| `IOS_PROVISIONING_PROFILE_NAME` | 描述文件名称（与 Xcode 中显示的一致） |
| `IOS_TEAM_ID` | Apple Developer Team ID |

生成 base64 示例（在本地执行，不要把输出发到聊天）：

```bash
base64 -i certificate.p12 | tr -d '\n'
base64 -i profile.mobileprovision | tr -d '\n'
```

工作流会在临时 keychain 中导入证书、安装描述文件、生成 `exportOptions.plist`，执行 `flutter build ipa --export-options-plist`，并上传可安装的 Ad Hoc IPA。
