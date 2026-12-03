# Protocol evidence and Android mapping

## Source

Analysis target: `一体机配置工具1.2.1.53.zip`, especially `VzLPRSDK.dll` (PE32/i386, SDK 2.1.6.5). The DLL cannot be loaded by Android. This document records the portable HTTP/JSON evidence used by the app.

## Verified strings

```text
/vb.htm?getnetip&getnetmask&getgateway&getdnsip
/vb.htm?netip=%s&netmask=%s&gateway=%s&dnsip=%s&httpport=%d
/vb.htm?paratest=softwareversion
/vb.htm?ipcamrestartcmd
/avsjson.php?channel=0
AVS_GET_ENCODE_PARAM
AVS_SET_ENCODE_PARAM
AVS_GET_OSD_PARAM
AVS_SET_OSD_PARAM
AVS_GET_MANU_RESULT_PARAM
AVS_SET_MANU_RESULT_PARAM
/login.php
{"username":"%s","password":"%s"}
```

## Implemented direct operations

| Operation | Request | Confidence |
|---|---|---|
| Network read | GET `/vb.htm?getnetip&getnetmask&getgateway&getdnsip` | High; response parser supports key=value and JSON variants |
| Network write | GET `/vb.htm?netip=...` | High request contract; success requires explicit device response/readback |
| Firmware | GET `/vb.htm?paratest=softwareversion` | High |
| Restart | GET `/vb.htm?ipcamrestartcmd` | High; confirmation required |
| Encode/OSD/manual | POST JSON to `/avsjson.php?channel=0` | Request types proven; unsupported firmware returns web fallback |

## Authentication

The SDK contains both cookie login (`/login.php`, `Set-Cookie: sessionID`) and proprietary TCP login/auth. Ordinary verified HTTP calls use a cookie jar and optional HTTP Basic credentials. Camera whitelist sync additionally implements the portable subset of the private BUS protocol below. Credentials are encrypted with Android Keystore and never logged.

### Verified HTTP login encoder

`GET /vb.htm?gethwinfo` establishes the device cookie. `POST /login.php` then sends a raw Base64 value (no form-field name) with `Content-Type: application/x-www-form-urlencoded` and HTTP Basic auth:

- Header: two little-endian u32 values, current second and minute.
- Plaintext: UTF-8 `username:password`.
- Key: `K0=e5a4a9e5a4a900000000000000000000`; `LOGIN_KEY=AES-128-ECB(K0,K0)`.
- Cipher: AES-128-CTR, initial counter = header followed by eight zero bytes.
- Body: Base64(header || ciphertext), unwrapped.
- Success gate: HTTP 200, response body `OK`, and `Set-Cookie`.

Vectors: `admin/admin`, second 2/minute 50 -> `AgAAADIAAAAkqKJZNC+e9+PS8w==`; `admin/123456`, second 33/minute 49 -> `IQAAADEAAABqTh2MtGpXvvDIH24=`.

Both HTTP clients use this encoder. Credential-bearing HTTP is refused for public IPv4, IPv6, and non-literal hostnames; only `localhost` and private/loopback/link-local IPv4 are allowed. Redirects are disabled and the process cookie jar is keyed by host and port.

## Private BUS whitelist subset

Independent loopback evidence: `analysis/re/debug-work/vz_whitelist_poc.py` and `analysis/re/debug-work/vz_whitelist_poc_report.json` outside the Android source tree. The POC completed 10 request/response pairs over real loopback sockets with result `PASS`.

Frame in both directions:

```text
56 5a 00 00 || u32be(payload_length) || compact UTF-8 JSON
```

The SDK maximum payload is `0x7d000`. Session sequence:

1. `{"cmd":"start_login","id":12345,"module":"TCP_BUS_REQUEST","block_flag":1}`. Response must contain `state:200`, `active_id`, and `signature`.
2. `{"cmd":"login_authentication","id":"132156","module":"TCP_BUS_REQUEST","block_flag":1,"authentication":"<Base64 HMAC20(username, signature)>","encrypt_method":12345}`. Response must contain `state:200`.

The custom HMAC-like wrapper and hash are implemented in `VzHash.kt`. Verified vector: username `admin`, signature `test` -> `hO1KrrBNUZd/JLs0TnfP6ddT1Ic=`.

Whitelist requests use `module:"BUS_WHITE_LIST_REQUEST"`:

- Count: `type:"get_white_list_count"`, id `999999`, body `{plate:""}`; response `body.total_count`.
- Select: `type:"select_white_list"`, id `1321`, body `{plate,start_pos,select_count}`; response `body.dldb_rec` is an array. Pages are read until the device count is reached or an empty page terminates safely.
- Write: `type:"replace_white_list"`, id `1321`, body `{dldb_rec:[<record object>,...]}`. DLL function `0x10044670` loops over the supplied record count and serializes an array. This command replaces the complete device list, so the app must show a destructive-action confirmation and read the full list back after writing.
- Delete: `type:"delete_white_list"`, id `1321`, body `{plates:[...]}`; the client snapshots first, validates optional `body.deleted`, reads back, confirms the plates are absent, and verifies unrelated rows did not change.

Record fields and wire types:

```json
{"enable_time":"YYYY-MM-DD HH:MM:SS","overdue_time":"YYYY-MM-DD HH:MM:SS","enable":1,"seg_time_start":"HH:MM:SS","seg_time_end":"HH:MM:SS","context":"...","plate":"...","need_alarm":1}
```

`enable` and `need_alarm` are JSON integers 0/1, not booleans. `body.dldb_rec` is an array for both select and replace. A response module, when present, must match the request module; a present response id must match, while missing module/id fields remain compatible with the captured firmware behavior.

The corrected POC proves replacement: initial `[OLD0001]` becomes `[TEST0001]` after replace, count remains 1, and delete leaves an empty list. The app therefore labels the capability unknown until a physical camera succeeds, requires explicit confirmation for full-list replacement, and reports only readback-confirmed writes as synchronized. Single-record edits merge into a freshly read device snapshot so unrelated camera rows are preserved unless the user explicitly chooses “以本地列表完整替换”.

Firmware evidence from the VZ C3 image (`extracted/sqfs1/html/js/business.js:4926-4984`, `extracted/sqfs1/html/mobile/js/business.js:2930-2980,3367-3399`) proves an alternative web whitelist transport:

```text
POST /dbopr.php
body = JSON.stringify({cmd:"white_list_operator", id:"999999", operator_type:"select_count_by_plate"|"select_fuzzy"|"replace_white_list"|"delete_white_list", plate:"", start_pos, select_count, plates:[...], white_list_rec:[...]})
success = state_code == 200
```

`readAll` uses `select_count_by_plate` then paged `select_fuzzy`; write uses `replace_white_list`; delete uses `delete_white_list`. The app tries this firmware-proven HTTP transport first and falls back to the reverse-engineered TCP_BUS_REQUEST transport on failure. `/login.php` uses the AES-CTR `"天天"` key encoder already implemented in the app. Physical-camera validation is still required because firmware web paths can differ by model and build.

### VZ_C 9.1.3 firmware (1.1.3, PROVEN by disassembly)

A second, different model firmware was supplied by the user (`VZ_C_9.1.3.2021111502.bin`, 32,915,792 B, SHA-256 `367ffd48…`). Its filesystem was recovered from the UBI images (`analysis/firmware/vz_c_9_1_3/extracted/a/exec/app_entry_linux`); all offsets below are virtual addresses in that ELF (VA = file offset + 0x10000).

- `TcpProtoSession::ProcSessionReq` @0x299600 dispatches only on top-level `cmd` and string `id` (literal pool @0x648074/0x64807e). Its 20-entry session table @0x6582c0 has entry 14 = `white_list_operator` → `ProcReqForWhiteListOperator` @0x29c0f4 (flag=1, requires auth). The strings `module`, `block_flag` and `BUS_WHITE_LIST_REQUEST` have **zero** occurrences in this binary, so the old DLL-style envelope is not the native wire format here. `BUS_WHITE_LIST_INFO` appears only once at file 0x63f915 as an internal DP type, not a module. The dispatcher always writes `resp["cmd"]`, `resp["id"]` (string) and `resp["state_code"]=200`.
- The whitelist handlers read top-level fields only: `update_or_add` reads `dldb_rec` (array or single object), `delete` reads `plate` (singular), `select_count` reads nothing and returns top-level `total_count`, `select_fuzzy` reads `plate`/`start_pos`(0-based)/`select_count` and returns top-level `dldb_rec`. Record fields are strictly typed: `enable`/`need_alarm` must be JSON integers, all others strings. There is no `deleted` or `state` field.
- `CheckUserKey` @0x29605c passes `auth+0x48` (`encrypt_key`, default `"123456789"` @0x296cec) as the HMAC **key** and `auth+0x18` (the `signature` published by `GetEncryptInfoJson` @0x29614c) as the **message** to `HmacSha1ToBase64` @0x4b599c. The app therefore computes `Base64(HMAC-SHA1(key="123456789", message=signature))`, with a fallback to the legacy HMAC20 login. `"12345678-87654321"` at +0x30 is the device serial, not the HMAC key.
- `DboprHdl` @0x2c67d4 maps the web `cmd=white_list_operator` request into the BUS path by putting `operator_type` into DP `type` and the whole envelope into DP `body`. It calls the DP with a hard-coded 5000 ms timeout and, on failure, writes **no** response body: HTTP 200 with an empty body is the firmware's failure mode, which the app now reports as “固件不返回结构化错误” instead of treating it as success.

The client supports both schemas with `BusWhitelistSchema.AUTO` (NEW first, LEGACY on explicit `state!=200` rejection or silent read timeout); destructive writes are never resent on an ambiguous timeout. The private-BUS listening port is still UNKNOWN in this firmware (no literal in the ELF) and remains user-configurable, default 8131.

## Discovery implementation

Disassembly proves multicast groups `228.5.6.1` and `228.5.6.2` on UDP port `22100` (`VzLPRSDK.ascii.txt:43266-43267`, `VzLPRSDK.disasm.txt:255796-255797`), and exports named `VZLPRClient_StartFindDevice*` / `VZClient_StartFindDevice`, but the probe payload is built at runtime and remains UNKNOWN. A Wine trace showed the SDK can passively listen and invoke its callback on an injected `VS`/`VZ` announcement (`0x04=0x0102`, subtype `0x0509`, length field at `0x2c`, HTTP port at `0x34`, name at `0x38`, serial words at `0x14/0x18`), yet the announcement source port and full 716-byte layout are not proven.

The app therefore implements honest LAN search: scan the local `/24` over HTTP with bounded concurrency, confirm a camera only when `GET /vb.htm?gethwinfo` returns HTTP 200 and a valid hardware-info body, then optionally read firmware from `GET /vb.htm?paratest=softwareversion`. The VZ C3 firmware (`extracted/sqfs1/exec/web_run_rx:3679`) proves the real response format `OK gethwinfo=%02x...^%08x-%08x^...`, so both this format and the legacy `OK=` mock format are accepted; MAC, serial, name and firmware are parsed from it. It also passively joins `228.5.6.1` and `228.5.6.2` on UDP `22100` and treats datagrams as INFERRED hints; a hint IP must pass the same HTTP fingerprint gate before it is shown as CONFIRMED. No discovery probe payload is sent, no credentials are used, and "not found" does not imply "no camera". The camera firmware also contains `CHwInfoMulticast` / `CHwInfoMulticastIpv6` symbols and `228.5.6.4`, proving on-device hardware-info multicast behavior but not a recoverable wire format. `228.5.6.1` also appears in the unrelated `UpdateNetworkParam` broadcast path (`24099/23456`, 20-byte `htonl` payload), which is not discovery.

## Record-query limitation

The SDK contains:

```json
{"type":"sas_record_search","id":43,"module":"SAS_CACHE_REQUEST","block_flag":1,"body":{"sub_type":%d,"start_time":"%s","end_time":"%s","page_num":%d,"page_size":100}}
```

The exact HTTP endpoint/envelope was not proven. Remote query is therefore not enabled; the app supports local CSV and the verified device web record page.

## Fallback pages

Recovered from the desktop executable:

```text
/main.htm?SetNetPort
/main.htm?SetPlateDeviceIO
/main.htm?StorgeDeviceMana.htm
/main.htm?SetAlarm
/main.htm?PlatePictureView.htm
/main.htm?AddEditUsers.htm
/main.htm?Support
```

These are launched in an in-app WebView. A page opening is reported as “网页完成”, never as a device write confirmation.
