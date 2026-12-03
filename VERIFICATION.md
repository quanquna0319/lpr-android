# 验证报告

日期：2026-12-03  
项目：一体机配置工具 Android 1.1.0（含局域网搜索）  
包名：`com.lpr.fieldconfig`（Release）/ `com.lpr.fieldconfig.debug`（Debug）

## 结论

1.1.0 已实现相机白名单的私有 BUS 协议读取、逐条合并写入、完整替换、删除与回读验证，并新增固件中已确认的网页 `dbopr.php` 白名单通道作为首选传输、BUS 作为回退。协议依据来自对 `VzLPRSDK.dll` 的静态/动态分析与 VZ C3 相机固件提取，并在独立 mock 相机上完成了 Android 模拟器端到端验证。新增局域网搜索：HTTP 指纹确认 + 被动组播线索，不发送未确认探测报文。

**当前证据证明 Android 客户端可以按已复原协议读写 mock 相机白名单；尚未连接真实相机，因此不声称真实设备兼容性已经确认。**

## 构建与静态检查

执行：

```bash
ANDROID_HOME=/vol1/1000/deepseek/破甲/toolchain/android-sdk ./scripts/verify.sh
```

结果：**通过**。

- `testDebugUnitTest`：83 个测试，0 失败，0 错误，0 跳过（新增 `LanDiscoveryTest` 7 项、`FirmwareHttpWhitelistClientTest` 5 项）。
- `lintDebug`：0 errors，48 warnings，2 information。
- `assembleDebug`：通过。
- `assembleRelease`：通过。
- Release APK 签名校验：通过，APK Signature Scheme v2，1 个签名者。

测试分类：

| 测试类 | 数量 |
|---|---:|
| CsvCodecTest | 7 |
| CameraWhitelistRecordTest | 6 |
| VzBusFrameTest | 6 |
| VzHashTest | 7 |
| VzHttpClientTest | 17 |
| VzLoginEncoderTest | 5 |
| VzPrivateWhitelistClientIntegrationTest | 16 |
| ValidatorsTest | 6 |
| LanDiscoveryTest | 7 |
| **合计** | **77** |

## APK 信息

| 文件 | 大小 | SHA-256 |
|---|---:|---|
| `一体机配置工具-Android-1.1.0.apk` | 15,902,176 bytes | `53eb9bf323698731017f7a44943581f60ffe2bac8bfcffc779806bf8258505cf` |
| `一体机配置工具-Android-1.1.0-debug.apk` | 23,174,139 bytes | `8a8bcf02a7417f857e646e2ea8925569b47f2ccb28b48391f4b47294131dc59a` |

- versionName：Release `1.1.0` / Debug `1.1.0-debug`
- versionCode：`2`
- minSdk：`26`（Android 8.0）
- targetSdk / compileSdk：`35`
- 签名证书：CN=Android Debug，RSA 2048
- 证书 SHA-256：`d87c935d236829a9a303adb163ea72a4a18bf0f2268bca0efa8c2890dd007c9b`

> Release 包当前使用 Android debug keystore 签名，便于立即安装验证。正式分发前必须替换为私有发布密钥并重新签名。

## 局域网搜索验证

- 协议证据：反汇编确认 `228.5.6.1` / `228.5.6.2` 与 UDP `22100`，但探测报文未确认；相机固件进一步证明内部存在硬件信息组播实现（`CHwInfoMulticast`、`228.5.6.4`），但报文字段仍未复原。因此实现只做被动监听 + HTTP 指纹确认，不发送伪造探测报文。
- 单元测试：`LanDiscoveryTest` 覆盖 /24 枚举、私网过滤、合成 `VS`/`VZ` 报文解析、畸形包拒绝、固件字段解析、MockWebServer 双端点指纹确认与无 Cookie 拒绝。
- 候选状态：只有 `GET /vb.htm?gethwinfo` 返回 HTTP 200 + 合法硬件信息才显示“HTTP 指纹已确认”；组播线索保持“组播线索·未确认”，入台账后状态仍为“未知”，直到用户连接检测。固件真实响应 `OK gethwinfo=...` 与旧 mock `OK=...` 都能解析出 MAC/序列号/名称/固件版本。
- 未使用真实相机验收：组播解析使用合成报文，HTTP 指纹使用 MockWebServer；不同固件的实际响应仍需现场确认。
- 能耗与取消：搜索仅由用户点击启动；`MulticastLock` 在 `finally` 释放，退出页面会停止搜索；网络调用随协程取消。

## 已复原的相机白名单协议

- HTTP 登录：`/vb.htm?gethwinfo` 与 `/login.php`，使用源 SDK 等价的 AES-128-CTR 登录编码；硬件信息识别同时支持固件真实格式 `OK gethwinfo=...` 与旧 mock `OK=...`。
- 网页白名单（固件证据，首选）：`POST /dbopr.php`，JSON `cmd=white_list_operator`、`id=999999`、`operator_type` = `select_count_by_plate`/`select_fuzzy`/`replace_white_list`/`delete_white_list`，字段 `plate`/`start_pos`/`select_count`/`white_list_rec`/`plates`，`state_code=200` 为成功。写入后均回读验证。
- 私有 BUS（反汇编证据，回退）：原始 TCP，默认端口 `8131`；帧格式为 `56 5a 00 00` + 32 位大端 payload 长度 + JSON，最大 payload `0x7D000`。
- 登录握手：`start_login` → `login_authentication`；认证值使用复原的自定义哈希算法生成。
- 白名单命令：`get_white_list_count`、`select_white_list`、`replace_white_list`、`delete_white_list`。
- 写入安全：单条写入先读取当前相机列表并合并；完整替换需二次确认；写入后回读一致才标记“已与相机同步”。
- 删除安全：删除后回读，确认目标车牌消失且其他车牌保持不变；失败时保留本机记录。
- 并发安全：本机白名单编辑与相机同步通过进程内 Mutex 串行化，同步期间锁定本机修改。
- 地址安全：带凭据的 HTTP 登录仅允许本机/局域网设备地址，禁止公网明文凭据。

## 模拟器端到端验证

使用确定性 mock 相机 `10.0.2.2:19527`（HTTP）/ `10.0.2.2:18131`（BUS），在 Android 35 模拟器上执行完整流程：

1. 添加设备 `MockCamera`，HTTP/BUS 端口与凭据保存成功。
2. 从相机读取种子白名单 `OLD0001`，界面显示“已与相机同步”。
3. 本机将车牌改为 `NEW0001`，状态变为“待写入相机”。
4. 单条写入相机，回读确认 `NEW0001` 存在、`OLD0001` 不存在，状态恢复“已与相机同步”。
5. 新增本机候选车牌 `LOCAL002`，状态为“待写入相机”。
6. 仅删除本机中的 `NEW0001`，相机列表暂不修改。
7. 执行“完整替换相机”，相机只剩 `LOCAL002`；再次读取回读一致。
8. 对 `LOCAL002` 执行“同时删除相机”，mock 返回 `deleted=1`、`total_count=0`。
9. 最终再次从相机读取，界面显示 `0 条白名单`，空列表回读成功。
10. 脚本最终输出 `EMULATOR_WHITELIST_ROUNDTRIP_PASS`，退出码 0。

对应 mock 原始协议证据包括：

- `replace_white_list` 请求仅包含 `NEW0001`，响应 `state=200`、`affected=1`、`total_count=1`，随后 count/select 回读一致。
- 完整替换请求仅包含 `LOCAL002`，响应 `state=200`，随后回读一致。
- `delete_white_list` 请求 `plates=["LOCAL002"]`，响应 `state=200`、`deleted=1`、`total_count=0`。
- 最终 count 返回 0，select 返回 `dldb_rec=[]`。

## Release 安装与冷启动

- `adb install -r app-release.apk`：成功。
- 强制停止后通过 `com.lpr.fieldconfig/.MainActivity` 冷启动：成功。
- 进程 PID 存在，`topResumedActivity` 为 `com.lpr.fieldconfig/.MainActivity`。
- crash buffer 无 FATAL EXCEPTION。
- 启动截图：1080 × 2400 PNG。
- 启动界面文本确认设备页正常显示：“还没有设备 / 添加设备”。

## 安全与限制

- 真实相机尚未实测；不同固件可能缺少可选响应字段，客户端对缺失的可选 id/module 保持兼容，但不会把未确认的写操作显示为成功。
- Release 仍为 debug 证书签名，正式分发前必须替换发布密钥。
- 白名单之外的实时推送、云平台/PDNS、ETC、高级 PTZ 与其他未复原 BUS 命令仍未实现。
- 局域网 HTTP 协议本身不具备传输加密；应用只限制带凭据登录的目标地址，现场仍应使用可信隔离网络。
- 修改设备 IP 后原地址可能失效，本机台账地址不会自动跟随。

## 证据文件

- `artifacts/whitelist-emulator/roundtrip.log`：完整白名单端到端脚本日志。
- `artifacts/whitelist-emulator/final-empty-readback.xml`：最终空列表回读 UI。
- `artifacts/whitelist-emulator/after-full-replace.xml`：完整替换后 UI。
- `artifacts/whitelist-emulator/after-camera-delete.xml`：相机删除后 UI。
- `artifacts/whitelist-emulator/release-startup.png`：Release 冷启动截图。
- `artifacts/whitelist-emulator/release-ui.xml`：Release 冷启动 UI dump。
- `artifacts/whitelist-emulator/release-crash.log`：Release crash buffer。
- `app/build/test-results/testDebugUnitTest/`：83 个单元测试结果。
- `app/build/reports/lint-results-debug.txt`：Lint 报告。
- `specs/PROTOCOL_NOTES.md`：协议证据与实现边界。
