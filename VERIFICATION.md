# 验证报告

日期：2026-12-03  
项目：一体机配置工具 Android 1.1.3（含局域网搜索、白名单传输兼容与 VZ_C 9.1.3 新固件协议修复）  
包名：`com.lpr.fieldconfig`（Release）/ `com.lpr.fieldconfig.debug`（Debug）

## 结论

1.1.0 已实现相机白名单的私有 BUS 协议读取、逐条合并写入、完整替换、删除与回读验证，并新增固件中已确认的网页 `dbopr.php` 白名单通道作为首选传输、BUS 作为回退。协议依据来自对 `VzLPRSDK.dll` 的静态/动态分析与 VZ C3 相机固件提取，并在独立 mock 相机上完成了 Android 模拟器端到端验证。新增局域网搜索：HTTP 指纹确认 + 被动组播线索，不发送未确认探测报文。

**当前证据证明 Android 客户端可以按已复原协议读写 mock 相机白名单；尚未连接真实相机，因此不声称真实设备兼容性已经确认。**

1.1.1 针对现场真实相机回传的错误修复了白名单写入的两个传输层缺陷：网页 `dbopr.php` 超时后不再每次重等满超时（同一地址 5 分钟内直接走私有 BUS），BUS 响应 `id` 与请求不一致时不再判失败（部分固件回填自身序列号），只在状态码拒绝时报错，并同时给出请求 id 与响应 id。

1.1.2 继续修复现场回传的 `设备响应缺少有效字段：active_id`：固件 `tcp_rx_app` 的登录挑战模板里 `active_id` 是数字（`{"active_id":0,...}`），旧代码按字符串读取必然失败；同时固件鉴权级别包含“none encrypt”，设备可能只回状态码、不下发 `signature`。1.1.2 兼容数字与字符串两种 `active_id`、兼容字段位于顶层或 `body` 内、无挑战时跳过认证直接进入业务请求（读写结果与回读仍是唯一成功依据），并在错误里附带原始响应片段。**1.1.2 尚未经真实相机复测，现场结论仍以用户回传为准。**

1.1.3 按用户提供的正确型号固件 `VZ_C_9.1.3.2021111502.bin`（32,915,792 B，SHA-256 `367ffd48…`）重新取证，修复现场回传的 `私有BUS通道:无法连接设备私有BUS；网页通道:无法连接设备网；接口无响应(替换白名单)，该型号可能未启用/dbopr.php`：

- 固件证据（`extracted/a/exec/app_entry_linux` 反汇编，VA）：`TcpProtoSession::ProcSessionReq` @0x299600 的命令分派表 @0x6582c0 只按顶层 `cmd`/`id` 分派，`white_list_operator` → handler 0x29c0f4；整个二进制对 `module`/`block_flag`/`BUS_WHITE_LIST_REQUEST` 0 命中，说明新固件 BUS 帧与旧 DLL 帧不同。`CheckUserKey` @0x29605c 调用 `HmacSha1ToBase64(key=auth+0x48 encrypt_key, message=auth+0x18 signature)`，默认 encrypt_key `123456789` @0x296cec，推翻此前“HMAC 用户名/签名”假设。`DboprHdl` @0x2c67d4 调 DP 写白名单但硬编码 5 秒超时且失败不写任何响应体，解释网页通道空响应。
- 修复：BUS 白名单客户端新增 `BusWhitelistSchema { AUTO, NEW, LEGACY }`，AUTO 先按新固件顶层 `cmd`/`operator_type` 帧读写，收到明确 state≠200 或静默读超时才回退旧帧；写操作在协议明确拒绝前不会重复下发。`start_login` 下发的 `signature` 用 `HMAC-SHA1(encrypt_key, signature)` 鉴权，失败再试老式 HMAC20。`FirmwareHttpWhitelistClient` 主写操作符改为固件中已确认的 `replace_white_list`/`delete_white_list`，HTTP 200 空 body 明确报“固件不返回结构化错误”，不误判为成功；read/call 超时放宽到 7/12 秒，超时缓存从 5 分钟缩短为 30 秒。UI 错误卡片按通道拆分，分类显示连接/超时/协议拒绝/接口不支持并保留原始诊断。
- 边界：新固件的私有 BUS 监听端口在二进制里没有字面量证据，仍沿用可配置的默认 8131；**1.1.3 尚未经真实相机复测**，现场结论仍以用户回传为准。

## 构建与静态检查

执行：

```bash
ANDROID_HOME=/vol1/1000/deepseek/破甲/toolchain/android-sdk ./scripts/verify.sh
```

结果：**通过**。

- `testDebugUnitTest`：102 个测试，0 失败，0 错误，0 跳过（1.1.3 新增 `VzBusWhitelistNewFirmwareTest` 9 项与 FirmwareHttpWhitelistClient 扩展 6 项；旧 BUS 集成测试显式锁定 LEGACY 帧；1.1.2 新增 2 项：数字 `active_id` 兼容、无挑战时跳过认证；1.1.1 新增/改写 4 项）。
- `lintDebug`：0 errors，33 warnings。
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
| VzPrivateWhitelistClientIntegrationTest | 19 |
| VzBusWhitelistNewFirmwareTest | 9 |
| FirmwareHttpWhitelistClientTest | 12 |
| ValidatorsTest | 6 |
| LanDiscoveryTest | 8 |
| **合计** | **102** |

## APK 信息

| 文件 | 大小 | SHA-256 |
|---|---:|---|
| `一体机配置工具-Android-1.1.3-debug.apk` | 23,229,535 bytes | `6a3a2dea8df72d2f27d31c8f2d19709d1cd595552338610c86c2cca4fa66e55d` |
| `一体机配置工具-Android-1.1.2-debug.apk` | 23,190,527 bytes | `c861fa350a9bdb66ddb798e4fa798212eb47ffb4fd5d643fe6177672c9bf9d1a` |
| `一体机配置工具-Android-1.1.1-debug.apk` | 23,190,523 bytes | `cc41652cd6c9bfe79f26f20e15ffa1dbe182bd69b5b8b715b196b64301b51e76` |
| `一体机配置工具-Android-1.1.1.apk` | 15,975,992 bytes | `eaf6c8e710d80089d8958d27fd13a0a321adb8fc016239a98615bc906292f842` |

- versionName：Release `1.1.3` / Debug `1.1.3-debug`
- versionCode：`5`
- v1.1.0 的 APK 仍保留在 GitHub Release `v1.1.0` 与 `deliverables/一体机配置工具-Android-1.1.0.apk`。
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
- 私有 BUS（反汇编证据，回退）：原始 TCP，默认端口 `8131`；帧格式为 `56 5a 00 00` + 32 位大端 payload 长度 + JSON，最大 payload `0x7D000`。1.1.3 起同时支持 VZ_C 9.1.3 新固件的顶层 `cmd`/`operator_type` 帧（无 `module`/`body`），默认 AUTO 自动识别。
- 登录握手：`start_login` → `login_authentication`；1.1.3 新固件认证值为 `Base64(HMAC-SHA1(key=encrypt_key, message=signature))`（encrypt_key 默认 `123456789`），并保留旧式 HMAC20 回退。
- 白名单命令：旧帧 `get_white_list_count`/`select_white_list`/`replace_white_list`/`delete_white_list`；新固件顶层帧 `update_or_add`/`delete`/`select_count`/`select_fuzzy`（`replace_white_list`/`delete_white_list` 作为网页 DP 路径操作符）。
- 写入安全：单条写入先读取当前相机列表并合并；完整替换需二次确认；写入后回读一致才标记“已与相机同步”。
- 删除安全：「仅删除本机」只移除本机记录；「仅删除相机」先向相机发删除请求并回读，确认目标车牌消失且其他车牌保持不变后才算成功，成功时本机记录保留并标记为「待写入相机」，失败时本机记录不变。
- 并发安全：本机白名单编辑与相机同步通过进程内 Mutex 串行化，同步期间锁定本机修改。
- 地址安全：带凭据的 HTTP 登录仅允许本机/局域网设备地址，禁止公网明文凭据。

## 1.1.2 BUS 登录挑战兼容

现场真实相机报 `无法连接设备网页服务：该设备网页白名单接口此前无响应，本次直接使用私有 BUS 通道；设备响应缺少有效字段：active_id`。

- 固件证据：`sqfs1/exec/tcp_rx_app` @0x8bbe1 的登录挑战模板为 `{"active_id":0,"encrypt_key":"123456789","encrypt_method":[{"method_index":0,"method_name":"none encrypt"},…]}`，`active_id` 是数字；同文件 @0x8fba6 的日志字符串含 `LoginAuth %d`、`none encrypt`、`must login`、`must login and encrypt`，说明设备存在“无需登录鉴权”级别。
- 修复：`active_id`/`signature` 读取兼容字符串与数字、兼容顶层与 `body` 嵌套；无 `signature` 时按“设备未启用挑战”跳过 `login_authentication`，直接进入业务请求；`login_authentication` 被拒绝时错误前缀为 `设备登录鉴权被拒绝`；挑战解析失败时错误附带截断到 320 字符的原始响应。
- 回退通道失败信息改为先列私有 BUS 的真实原因、后列网页通道说明，并保留异常消息（此前被折叠成“通道异常”）。
- 边界：跳过认证不等于放弃校验——`readAll` 与写后回读仍是唯一成功依据，失败会原样上报，不会伪造成功。

## 1.1.1 白名单传输兼容修复

现场真实相机写入白名单时返回 `无法连接设备网页服务：timeout；设备响应 ID 不匹配`，而相机侧可能已经写入，属于“报失败但实际生效”的误导性错误。

- 原因一（主通道）：`POST /dbopr.php` 在部分型号上无响应，客户端被 12 s 读超时拖住，且每次写入都重新等待。
- 原因二（回退通道）：BUS 响应 `id` 未回显请求值（固件填入自身序列号），旧逻辑在第一个响应就抛 `设备响应 ID 不匹配`，导致从未进入真正的写操作。
- 修复一：BUS 不再硬校验 `id`，只保留 `module` 校验；每个操作独立连接、单帧在途，操作类型已可区分响应。状态码读取兼容 `state` 与 `state_code`，拒绝时错误信息包含 `state`、请求 id、响应 id。
- 修复二：`/dbopr.php` 使用独立 OkHttp 客户端（4 s 连接 / 5 s 读 / 8 s 总超时）；同一 `host:port` 超时后 5 分钟内直接走 BUS，避免重复等待。
- 修复三：`replaceAll` 先捕获 `ProtocolException` 再捕获 `IOException`，协议错误不再被误报成“无法连接设备网页服务”。
- 未改动：`CameraWhitelistRecord` 的整型字段仍拒绝数字字符串（固件按 JSON 数字发送，`CameraWhitelistRecordTest` 明确锁定该行为）。

验证边界：以上修复由 85 项单元测试覆盖，其中 4 项针对本次缺陷；尚未连接真实相机复测，真实固件行为仍需现场确认。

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
- `app/build/test-results/testDebugUnitTest/`：85 个单元测试结果。
- `app/build/reports/lint-results-debug.txt`：Lint 报告。
- `specs/PROTOCOL_NOTES.md`：协议证据与实现边界。
