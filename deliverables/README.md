# 一体机配置工具 · Android 1.1.4

> **1.1.4 行为修复**：白名单页原「同时删除相机」按钮改为「仅删除相机」。新行为只删除相机侧白名单并回读确认，**本机记录保留**并标记为「待写入相机」，不再连带删除本地数据。同步服务、界面文案与验证说明已同步更新。仓库 README「下载与 GitHub 自动构建」一节给出 APK 下载链接；APK 二进制不提交进仓库，以 GitHub Release 附件交付。

中维/威智（VZ）车牌识别一体机的现场配置客户端。用来在局域网内给相机添加、修改、删除**白名单**车辆（车牌号 + 有效期 + 允许通行时段），并读写相机的基础配置。

- 旧版 Windows 工具需要装 VzLPRSDK.dll 和一堆运行库，笔记本上经常跑不起来；这个 APK 直接装手机，现场接同一个交换机就能改白名单。
- 不运行任何 Windows DLL，走的是从固件和 SDK 里复原出来的相机 HTTP/JSON 接口（登录 + `/dbopr.php`）。

## 一、安装包信息

| 项目 | 值 |
|---|---|
| 文件名 | `lpr-android-1.1.4-release.apk`（本文后续文件名与哈希以 1.1.3 历史交付为例；1.1.4 的实际文件与校验和见 [Release v1.1.4](https://github.com/quanquna0319/lpr-android/releases/tag/v1.1.4) 附件与 `SHA256SUMS.txt`） |
| 大小 | 1.1.3 为 16,014,996 字节（约 15.3 MiB）；1.1.4 以 Release 附件为准 |
| 版本 | 1.1.4：versionName `1.1.4` / versionCode `6`；1.1.3 历史包为 versionName `1.1.3` / versionCode `5` |
| 包名 | `com.lpr.fieldconfig` |
| 显示名称 | 一体机配置工具 |
| 最低系统 | Android 8.0（API 26 / minSdk 26） |
| 目标系统 | Android 15（API 35 / targetSdk 35、compileSdk 35） |
| 签名 | Android debug keystore（CN=Android Debug，RSA 2048），证书 SHA-256 `d87c935d236829a9a303adb163ea72a4a18bf0f2268bca0efa8c2890dd007c9b` |
| 签名方案 | APK Signature Scheme v2 |
| SHA-256（1.1.4 release APK） | `1e164c454d4f258cf5015d498e5f8c1dafbe61329bebc18b771baace2851a4b1` |

> **签名说明（重要）**：这个包用 Android 通用 debug 证书签名，方便本机直接交付、就地安装验证。它不是正式商店分发的密钥。正式对外分发前必须换私钥重新签名，否则任何拿到 debug.keystore 的人都能签出"看起来一样"的包。
>
> 另注意包名：Debug 包是 `com.lpr.fieldconfig.debug`，Release 包是 `com.lpr.fieldconfig`，两者可以同时装在一台手机上互不冲突。

## 二、安装

### 方式 A：手机直接装

1. 把 `一体机配置工具-Android-1.1.3.apk` 拷到手机（微信/QQ 传文件、U 盘、数据线都行）。
2. 点击安装。系统提示"禁止安装未知应用"时，去 **设置 → 应用 → 特殊权限 → 安装未知应用**，给文件管理器/浏览器打开权限。
3. 装完直接打开，不需要额外配置。

### 方式 B：adb 安装（可覆盖旧版、可降级）

```powershell
adb install -r -d 一体机配置工具-Android-1.1.3.apk
```

- `-r`：已装同包名时替换安装。
- `-d`：允许版本号降级（从 debug 包换 release 包、或装回旧版时有用）。
- 装完可以删掉安装包，应用不依赖外部文件。

### 校验安装包

下载或拷贝后先核对哈希，确认文件没被改坏：

```powershell
Get-FileHash .\一体机配置工具-Android-1.1.3.apk -Algorithm SHA256
```

应输出 `75CE279FBD8B9842F58775FD143A2CB9E11DE41DD2517819C05B61D63A2E7636`。本目录的 `SHA256SUMS.txt` 里有一份完整清单。

## 三、网络前提（必须满足）

1. **手机和相机必须在同一个网段**。相机默认 IP 形如 `10.0.0.89`，手机就连同一台交换机 / 同一个 AP，拿到 `10.0.0.x` 的地址。手机走 4G/5G 或别的 VLAN 是连不上的。
2. 手机连的 AP 不要开"客户端隔离 / AP 隔离"，否则同网段也互相 ping 不通。
3. 相机的网页是**明文 HTTP**（80 端口），安卓 9 以后默认禁止明文流量。**本应用已经放开 cleartext**，不需要你改系统设置，也不需要装证书。
4. 私有 BUS 通道默认走 TCP **8131**，部分固件可能不同，添加设备时可以改。

先用浏览器验一下通路，能打开 `http://10.0.0.89/` 出现登录页，说明网络没问题。

## 四、首次使用：添加设备

打开应用 → 底部「设备」→ 右下角 **+** 或「添加设备」，填这些字段：

| 字段 | 说明 | 典型值 |
|---|---|---|
| 设备名称 | 自己看得懂就行，只存在本机 | `Camera-A` |
| 停车场 / SN | 可选，台账检索用 | 留空 |
| 设备 IP | 相机的局域网地址 | `10.0.0.89` |
| HTTP 端口 | 相机网页端口 | `80` |
| 私有 BUS 端口 | 私有协议端口（网页通道不通时回退用） | `8131` |
| 用户名 | 相机登录账号 | `admin` |
| 密码 | 相机登录密码 | `admin` |

### 为什么必须填用户名和密码

相机的白名单操作有 **capability 门禁**：没登录、或登录态失效时，`/dbopr.php` 会直接被拒（返回超时或者空 body）。不填账号密码，白名单页的所有读/写按钮都会失败，界面上表现为"接口无响应"。

账号密码是**跟着设备记录保存**的，只用于这一台设备，不会上传到任何地方。填一次，后面每次操作自动登录。

> 登录成功与否的判据是 **HTTP 200 且响应体精确等于 `OK`**。老版本的客户端错误地要求响应里带 `Set-Cookie`，在真机上永远判失败——这个坑 1.1.3 已经修掉。

### 连接检测

设备卡片上有连接检测。能连上会显示固件版本（例如 `9.1.3.2021111502`），连不上会显示具体原因（连接拒绝 / 超时 / 凭据错误）。

## 五、白名单操作

进底部「白名单」页，顶部**当前设备**下拉里选中刚建好的设备。此时列表显示的是本机记录，不一定是相机里的内容。

### 1. 从相机读取

点 **「从相机读取」** → 把相机当前白名单拉下来覆盖本机列表。读回来的每条都会标"已与相机同步"。

- 相机是空表时会返回 `dldb_rec: null`，应用按"0 条白名单"处理，不会崩。
- 读失败会显示具体通道和原因（网页通道 / 私有 BUS 通道分别报错）。

### 2. 完整替换相机

点 **「完整替换相机」** → 二次确认 → 把本机整份白名单写到相机，**并删除相机里不在本机列表中的车牌**。

这条是真正的"全量覆盖"，等于让相机白名单变成手机上这份。适合批量换名单的场景。执行完会回读校验，一致才显示"已与相机同步"。

> 如果只想加几条、不想动相机已有记录，别用完整替换，用下面的单条写入。

### 3. 单条写入 / 删除

每条白名单卡片右上角有两个图标：

- **写入相机**（云上传图标）：把这一条合并进相机。先读相机当前列表 → 合并本条 → 写回 → 回读确认。不会动其它车牌。
- **删除白名单**（垃圾桶图标）：弹出「删除白名单？」对话框，两个选项：
  - **仅删除本机**：只从手机列表里删掉，相机不动。
  - **同时删除相机**：先删相机再删本机。相机侧按车牌精确删除，且应用禁止空车牌列表删除（防止把整张表清空）。

### 4. 新增 / 编辑白名单

点右下角 **+ 新增白名单**，或点卡片进入编辑。字段含义：

| 字段 | 含义 | 说明 |
|---|---|---|
| 车牌号 | 车牌文本 | 必填。中文车牌（豫A07Z62）和新能源牌都支持 |
| 启用此白名单 | 该条是否生效 | 关掉后这条在相机侧不生效（`enable=0`） |
| 过期日期 | `yyyy-MM-dd` | 可选。留空表示永不过期。相机会把它存成当天 `23:59:00` |
| 启用时间段 | 开关 | 打开后才能填起止时间；关闭表示全天放行（`time_seg_enable=0`） |
| 开始时间 / 结束时间 | `HH:mm:ss` | 允许通行的时段。00:00:00–00:00:00 表示不限时段 |
| 报警 | 是否触发报警 | 白名单车辆通行时是否也上报 |
| 车辆代码 | 本机字段 | **只存在手机上**，不会写到相机 |

保存后该条状态变成"待写入相机"，需要点卡片上的写入图标或整体完整替换才会生效到相机。

### 5. CSV 导入 / 导出

白名单页右上角两个图标：

- **导入**（向上箭头）：从 CSV 批量导入白名单。文件上限 **5 MiB**，编码用 UTF-8。
- **导出**（向下箭头）：把当前列表导出成 CSV，方便 Excel 编辑或备份。

CSV 列与相机字段一一对应（车牌号、启用、过期日期、时段起止等），可以导出一份当模板再改。示例见本目录 `车牌记录导出示例.csv`。

## 六、已确认的固件行为（应用已兼容，用户不用管）

以下都是真机实测发现的现象，写在这里便于对账：

1. **秒位被清零**：相机写入 `enable_time` / `overdue_time` 时会把秒位抹成 `:00`（实测提交 `2026-12-04 01:23:45`，回读 `2026-12-04 01:23:00`；过期日会归一成当天 `23:59:00`）。应用回读比较时按**分钟精度**比对，不会再误报"回读与提交不一致"。
2. **空表返回 null**：白名单为空时 `select_fuzzy` 返回 `"dldb_rec": null` 而不是 `[]`。应用按空数组处理。
3. **replace 是合并语义**：`replace_white_list` 按车牌合并更新，**不会删除**列表里缺失的车牌。真要删必须用 `delete_white_list` 带 `plates` 数组。
4. **删除必须带 `plates` 数组**：`delete_white_list` 不带 `plates` 数组时（缺字段、`plates:null`、或只传 `plate:""`），固件一律回 `state_code=401 Data Format Error`，不执行删除；`plates:[]` 回 200 但是空操作。应用侧仍然硬性拦截空列表删除（`FirmwareHttpWhitelistClient.kt:137-144`、`VzPrivateWhitelistClient.kt:230-236`），不依赖固件行为兜底。
5. **网页接口可能静默失败**：部分固件 `/dbopr.php` 内部超时后返回 HTTP 200 但 body 为空。应用不会把空 body 当成成功，会明确提示"固件不返回结构化错误"。

## 七、还能做什么

- **设备台账**：增删改查、搜索、连接检测、读固件版本、凭据加密保存。
- **网络参数**：读取/写入相机 IP、网关等（改 IP 前会确认，改完原地址失效需重新添加）。
- **视频 / OSD**：读取源工具支持的选项并做范围校验。
- **车牌记录**：浏览、筛选、CSV 导入导出。
- **规则**：触发间隔、方向、车牌宽度等规则的本地草稿与校验。
- **远程重启**：能力确认过的设备可以直接重启。

## 八、已知限制

- **未实现自动发现**：固件里的 UDP 组播地址/端口已定位，但探测报文内容还没复原，所以只做被动监听 + HTTP 指纹确认，不主动扫网段。
- **只实现了白名单相关的协议子集**：实时推送、云平台/PDNS、ETC、高级 PTZ 等 BUS 命令还没做。
- **网页接口随固件变化**：`/dbopr.php` 的可用性、超时行为不同固件不一样，遇到不通会自动回退私有 BUS。
- **明文传输**：相机本身就是 HTTP，登录凭据在局域网里是明文（应用已限制带凭据的登录只能打到本机/局域网地址，但网络层没有加密）。现场请用可信的隔离网络。
- **改 IP 不会自动跟随**：在应用里改了相机 IP，台账里的地址不会自动更新，需要手动改。
- **Release 用 debug 证书签名**：正式分发前必须换私钥重新签名。

## 九、出问题时先看这些

| 现象 | 优先检查 |
|---|---|
| 白名单页所有按钮都失败 | 设备记录里用户名/密码是否填了、是否 `admin/admin`；先用浏览器试登录网页 |
| "接口无响应" | 相机是不是同网段；AP 有没有开客户端隔离；相机网页能否打开 |
| 读取返回 0 条但相机里明明有 | 该固件 `dbopr.php` 可能不通，看错误卡片是不是走了私有 BUS 通道、BUS 端口是否 8131 |
| 写入后提示"回读不一致" | 先确认是不是 1.1.3 以前的版本（旧版按逐字符比较，必然误报）；1.1.3 已按分钟精度比对 |
| 加了几条但相机没变化 | 保存只写本机。要生效得点卡片上的写入图标，或整体「完整替换相机」 |
| 最后一条卡片的按钮点不到 | 1.1.3 已给列表底部留 96dp 空间避开悬浮按钮，旧版会有遮挡 |

## 十、目录内容

| 文件 | 说明 |
|---|---|
| `lpr-android-1.1.4-release.apk` | 1.1.4 Release 安装包（debug 证书签名，GitHub Release 附件） |
| `lpr-android-1.1.4-debug.apk` | 1.1.4 Debug 安装包（GitHub Release 附件） |
| `一体机配置工具-Android-1.1.3.apk` | 1.1.3 历史 Release 安装包（debug 证书签名） |
| `SHA256SUMS.txt` | 全部交付文件的 SHA-256 |
| `验证报告.md` | 真机联调证据、协议结论、本轮修复的缺陷 |
| `启动截图.png` | Release 包白名单页实拍（1920×1080，相机 Camera-A，5 条） |
| `设备能力检测截图.png` | Release 包设备详情页「检测设备能力」实拍（固件 9.1.3.2021111502、状态「在线」、五项能力已确认） |
| `白名单同步验证.log` | 相机侧原始交互记录（HTTP 网页通道 `/dbopr.php`，由真实 JSONL 日志转写）：合并语义、删除边界、401 用例、字段类型与取值范围容忍度；末尾附结论摘要 |
| `车牌记录导出示例.csv` | CSV 导出格式示例 |

## 十一、1.1.4 本轮变更：删除白名单改为「仅删除相机」

| 项目 | 1.1.3 及以前 | 1.1.4 |
|---|---|---|
| 按钮文案 | 「同时删除相机」 | 「仅删除相机」 |
| 删除范围 | 删相机 + 删本机记录 | 只删相机侧白名单 |
| 本机记录 | 被一并删除 | **保留**，状态标为「待写入相机」（`PENDING`、`lastSyncedAt=null`） |
| 回读失败 | 保留本机记录 | 同样保留本机记录，且本机状态不变 |

改动位置：`WhitelistSyncService.deleteOnCamera`（`WhitelistSyncService.kt:130`，`dao.delete(it)` → `dao.update(it.copy(syncState = PENDING, lastSyncedAt = null))`）；`WhitelistScreen.kt:659/706/716` 的说明、成功提示与按钮文案；仓库 `README.md`、`VERIFICATION.md` 的对应段落。

为什么要这样：原「同时删除相机」会连带删除本机白名单，用户只想从相机删一条时本地数据也跟着消失；1.1.4 让两个删除操作彻底分开，本机记录保留为待写入状态，用户可按需重新写回相机。

下载与校验：见 [Release v1.1.4](https://github.com/quanquna0319/lpr-android/releases/tag/v1.1.4) 附件中的 `lpr-android-1.1.4-release.apk` / `lpr-android-1.1.4-debug.apk` 与 `SHA256SUMS.txt`。

## 十二、1.1.3 本轮修复的缺陷

以下 7 个缺陷都是真机上实际复现、并有对应代码位置与验证记录的。使用者只需要知道以前会遇到什么、现在不会了，排查时可以对照。

| 编号 | 现象（1.1.3 之前） | 根因 | 修复位置 |
|---|---|---|---|
| E1 | 白名单页所有按钮报登录失败，但手机浏览器能正常登录相机 | 登录判据多要求了一个 Set-Cookie；真机成功只回 HTTP 200 + OK，失败才回 FAILED + sessionID=0 | `FirmwareHttpWhitelistClient.kt:202`、`VzHttpClient.kt:434`、`VzPrivateWhitelistClient.kt:369` |
| E2 | 相机白名单为空时「从相机读取」直接报错 | 固件空表返回 `dldb_rec: null` 而不是空数组，旧代码强转数组抛异常 | `FirmwareHttpWhitelistClient.kt:239-244`、`VzPrivateWhitelistClient.kt:505-510` |
| E3 | 「添加设备」对话框里「用户名」「密码」被挤出屏幕，滚不动，设备存不上凭据 → 白名单全废 | `AlertDialog` 内 8 个字段无高度约束、无滚动 | `DevicesScreen.kt:251-256` |
| E4 | 列表最后一张卡片右侧的写入/删除图标被「+ 新增」悬浮按钮压住，点不到 | `LazyColumn` 底部 `contentPadding` 只有 16dp，小于 FAB 高度 + 边距 | `WhitelistScreen.kt:476`、`RulesScreen.kt:181`、`RecognitionScreen.kt:279`、`DevicesScreen.kt:133` |
| E9 | 写入成功却提示「白名单已发送，但设备回读与提交内容不一致」 | 固件把 `enable_time` / `overdue_time` 的秒位清零，旧代码逐字符比较必然不等 | `VzPrivateWhitelistClient.kt:104`（`minutePrecision`）、`:94-95` |
| E15 | 「完整替换相机」不删相机里多出来的车牌，回读条数不符后报错 | 固件 `replace_white_list` 是按车牌合并/更新语义，不删缺失项；旧代码直接 `replaceAll` 就完事 | `WhitelistSyncService.kt:106-128` |
| E17 | 设备页「检测能力」把在线设备误报成「未确认配置能力」，固件读取/写入全部不可用 | 相机会话失效后访问 `/vb.htm`、`/avsjson.php` 返回的是 **HTTP 200 + 一段 `TimeOut / PleaseRelogging` HTML**，不是 401/403；旧代码只按状态码判定，永远不会触发重新登录 | `VzHttpClient.kt`（`exchange()` 内新增 `reloggedIn` 标志与 `isSessionTimeout(body)` 正文判定，命中即重新登录并重发原请求） |

### E15 说明（最影响使用体验的一条）

真机实测：相机 5 条时提交 6 条 → 相机变 6 条；再用原来那 5 条做「完整替换」→ 相机仍是 6 条。也就是说旧版的完整替换实际只是合并覆盖，界面上承诺的「删除相机中不在本机列表里的车牌」从来没发生过，而且随后的回读会因条数不符报失败。

1.1.3 改成（E15）：完整替换前先读出相机当前列表 → 算出本机没有的车牌 → 用 `delete_white_list` 带 `plates` 数组显式删掉 → 再 `replace_white_list` 写入。任何一步设备没确认（`SentUnverified`）就整体中止，不会留下删了一半又开始写的中间态。

## 十三、从源码构建（开发者）

### 环境要求

| 组件 | 要求 | 本机实测路径 / 版本 |
|---|---|---|
| JDK | 17 | `D:\Tools\JDK\jdk-17.0.20.1+1`（Temurin 17.0.20.1+1） |
| Android SDK | platforms/android-35、build-tools/35.0.0、platform-tools | `D:\Tools\android-sdk` |
| Gradle | 8.11.1（用仓库自带 wrapper，不用另装） | 官方源慢时走 `https://mirrors.cloud.tencent.com/gradle/gradle-8.11.1-bin.zip` |
| Kotlin | 随 Gradle 插件（2.x），本机走 in-process 编译策略 | `gradle.properties` |

### 构建命令

```powershell
$env:JAVA_HOME        = 'D:\Tools\JDK\jdk-17.0.20.1+1'
$env:ANDROID_HOME     = 'D:\Tools\android-sdk'
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
cd D:\dsh\lpr-android

# 只出 Release 包（交付用）
.\gradlew.bat --no-daemon --console=plain assembleRelease

# 两个包都出（联调用 debug，交付用 release）
.\gradlew.bat --no-daemon --console=plain assembleDebug assembleRelease

# 单测 + Lint
.\gradlew.bat --no-daemon testDebugUnitTest lintDebug
```

产物与报告位置：

| 内容 | 路径 |
|---|---|
| Release APK | `app\build\outputs\apk\release\app-release.apk` |
| Debug APK | `app\build\outputs\apk\debug\app-debug.apk` |
| 单元测试报告 | `app\build\reports\tests\testDebugUnitTest\index.html` |
| Lint 报告 | `app\build\reports\lint-results-debug.html` |

### 一条命令出交付包

```powershell
pwsh -File D:\dsh\release\build-release.ps1
```

该脚本会自己设好 JDK / SDK、跑 `clean assembleDebug assembleRelease`、把两个 APK 复制到 `D:\dsh\release\out\`、生成 `SHA256SUMS.txt` 与 `build-summary.json`，并打印文件大小。参数可覆盖：

```powershell
pwsh -File D:\dsh\release\build-release.ps1 -JavaHome 'D:\Tools\JDK\jdk-17.0.20.1+1' -AndroidHome 'D:\Tools\android-sdk'
```

### 本机构建注意事项

- **内存紧张会杀掉 Kotlin 守护进程**，表现为 `java.rmi.UnmarshalException ... java.net.SocketException: Connection reset`，随后 `Using fallback strategy: Compile without Kotlin daemon`。仓库 `gradle.properties` 已设 `kotlin.compiler.execution.strategy=in-process`、`org.gradle.workers.max=2`、`org.gradle.parallel=false` 规避。
- **Gradle 发行包**官方源在本机只有 80–90 KB/s，必然超时。换腾讯镜像后 23 秒下完：136,920,070 字节，SHA-256 `f397b287023acdba1e9f6fc5ea72d22dd63669d59ed4a289a29b1a76eee151c6`（与官方 `.sha256` 一致）。
- **Maven 中央仓**在本机偶发 `CRYPT_E_REVOCATION_OFFLINE`，curl 拉包时加 `--ssl-no-revoke` 可绕过。
- `systemProp.*` 参数必须写进 `gradle.properties` 或命令行带 `-D` 前缀；写成 `--.gradle.xxx` 会报 `Task '...' not found in root project 'LPRConfigTool'`。
- `local.properties` 已被 `.gitignore` 忽略（`.gitignore:3`），不要提交，里面是本机 SDK 路径。

### 仓库里不该提交的东西

`gradle.properties` 本机为低内存做过调整（`org.gradle.jvmargs` 降到 `-Xmx2560m` 等），是否入库由维护者决定；`hs_err_pid*.log` / `replay_pid*.log`（JVM 崩溃日志）与 `.kotlin/` 必须排除。

## 十三、代码结构（架构说明）

```text
app/src/main/java/com/lpr/fieldconfig/
├── MainActivity.kt / LprApplication.kt      应用入口、全局初始化
├── DeviceWebActivity.kt                     内嵌 WebView（兜底：直接打开相机自带网页）
├── data/
│   ├── AppDatabase.kt / Entities.kt / Daos.kt     Room：设备台账、白名单、车牌记录、规则草稿
│   ├── CsvCodec.kt / TableCsv.kt                  CSV 编解码（白名单 / 车牌记录导入导出，5 MiB 上限）
│   ├── SecureCredentialStore.kt                   相机密码加密保存（EncryptedSharedPreferences）
│   ├── net/
│   │   ├── VzHttpClient.kt                        相机 HTTP 基础客户端（登录、硬件信息、网络/OSD/视频）
│   │   ├── FirmwareHttpWhitelistClient.kt         ★ 网页通道白名单（POST /dbopr.php），首选通道
│   │   ├── VzPrivateWhitelistClient.kt            ★ 私有 BUS 通道白名单（TCP 8131），回退通道
│   │   ├── WhitelistClient.kt                     两条通道的统一接口
│   │   ├── VzLoginEncoder.kt / VzHash.kt          登录报文编码（AES-128-CTR）、鉴权哈希
│   │   └── CredentialHostGuard.kt                 带凭据的请求只允许打到私网地址
│   ├── discovery/                                 局域网发现（被动组播线索 + HTTP 指纹确认）
│   └── repository/
│       ├── Repositories.kt                        仓储层
│       └── WhitelistSyncService.kt                ★ 白名单同步编排：读取 / 单条写入 / 完整替换 / 删除 + 回读校验
├── domain/
│   ├── Models.kt                                  领域模型
│   └── Validation.kt                              车牌归一化、时间与 CSV 校验
└── ui/
    ├── LprApp.kt / navigation/Routes.kt           导航骨架
    ├── components/                                Compose 复用组件（PlateComponents.kt = 车牌卡片）
    ├── screens/                                   设备 / 白名单 / 识别 / 规则 / 网络 / OSD / 视频 / 更多
    └── theme/                                     主题（深色为主，现场强光下可读）
```

### 两条通道怎么选

**网页通道优先，私有 BUS 回退。**

- 网页通道 `POST /dbopr.php` 是固件里确认的白名单 DP 路径，实现简单、字段完整，作为首选。
- 网页通道超时（固件内部 5 秒硬超时、失败不写响应体）或明确不支持时，切到原始 TCP 8131 的 BUS 帧。
- 两条通道对上层暴露同一个 `WhitelistClient` 接口，所以同步逻辑（含回读校验、下面的 E15 显式删除）只写一份代码。
- 同一个 `host:port` 网页通道超时后，30 秒内直接走 BUS，不重复等满超时。

### 白名单同步的判定链

```text
用户点「从相机读取」
  → 通道选择（网页 → BUS 回退）
  → 登录（HTTP 200 且 body == "OK" 即成功）
  → select_fuzzy 取全表（空表返回 dldb_rec: null，按空数组处理）
  → 落库为「已与相机同步」

用户点「完整替换相机」
  → 二次确认对话框
  → 读相机现存列表
      → 算出「本机没有的车牌」
      → 非空则 delete_white_list(plates=[...])   ← E15 修复点
      → 设备未确认就整体中止
  → replace_white_list(本机全量)
  → 回读相机列表
      → 按分钟精度比对 enable_time / overdue_time（E9）
      → 按秒精度比对 seg_time_*
      → 完全一致才标记「已与相机同步」，否则如实报「回读不一致」

用户点卡片上的「删除白名单」
  → 弹「删除白名单？」两个选项
      → 仅删除本机：只删 Room 记录
      → 同时删除相机：delete_white_list(plates=[该车牌]) → 回读确认该车牌消失 → 再删本机
  → 空车牌列表被硬性阻止（固件对不带 plates 数组的删除请求回 401，不执行；应用侧不依赖固件兜底）
```

协议细节与实现规格见仓库 `specs/PROTOCOL_NOTES.md`、`specs/ANDROID_SPEC.md`。