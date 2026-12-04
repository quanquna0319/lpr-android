# Android implementation specification

## Goal

Ship an installable Android APK and reproducible source for a Chinese, phone-first configuration companion derived from the supplied Windows LPR tool. The app uses verified Vzicar HTTP/RTSP/JSON interfaces where possible and honest web fallback elsewhere.

## Confirmed product decisions

- Primary use: field single-device commissioning.
- Devices: unknown/multiple models; capability detection required.
- Integration: direct save preferred; device web fallback is acceptable for unsupported functions.
- Stack: Kotlin, Jetpack Compose, Material 3, Room, DataStore, OkHttp, kotlinx.serialization.

## Scope

### P0 — must ship

1. Project builds offline-free with Gradle and produces `app-debug.apk` and a release-signed debug-key APK.
2. App installs on Android 8+ and runs on an Android 15 phone emulator.
3. Five bottom destinations: 设备, 识别, 白名单, 规则, 设置.
4. Device inventory with manual add/edit/delete, search, status, encrypted optional password storage, and demo-data loader.
5. Device detail with connection probe, firmware/network read, capability summary, and device-web launcher.
6. Network editor with IPv4/subnet/DNS/port validation, local draft save, verified read/apply HTTP endpoints, and confirmation before changing IP.
7. Video/OSD editor with source-derived options and validation, local draft, direct HTTP only when the response contract is recognized; otherwise web fallback.
8. Plate record local browser, CSV import/export, filters, and detail fields.
9. Whitelist local CRUD, plate/time validation, CSV import/export, and direct camera read/write through the reconstructed private BUS protocol. Device writes require explicit confirmation and readback; real-camera capability stays unknown until a physical device succeeds.
10. Rule draft CRUD with trigger gap/direction/plate-width validation.
11. Import/export center using Android SAF; JSON configuration and CSV tables; no broad storage permission.
12. Settings: theme, dynamic color, demo data, clear local data, about/limitations.
13. Material 3 light/dark, 48 dp targets, system Back, edge-to-edge insets, Chinese copy, accessible status.

### P1 — implement if protocol evidence is sufficient

- RTSP live preview via Media3 ExoPlayer.
- Manual plate correction via `AVS_GET/SET_MANU_RESULT_PARAM`.
- LED and restart controls via verified `/vb.htm` endpoints.
- Device record query only after endpoint/envelope verification; otherwise local import plus web fallback.
- Firmware/config backup/restore entry points as web fallback; direct upload only after response verification.

### Explicit non-goals

- Running or bundling Windows PE DLLs on Android.
- Claiming real-time push, discovery payload, or record-query protocol details that are not verified.
- Vendor cloud/PDNS login, ETC, advanced PTZ, customer hierarchy, and private BUS commands other than the verified whitelist subset.
- Copying proprietary desktop skin art into the Android app.

## Verified device interface contract

Base URL: `http://<device-ip>:<http-port>`.

- Network read: `GET /vb.htm?getnetip&getnetmask&getgateway&getdnsip`.
- Network write: `GET /vb.htm?netip=<ip>&netmask=<mask>&gateway=<gw>&dnsip=<dns>&httpport=<port>`.
- Firmware: `GET /vb.htm?paratest=softwareversion`.
- Restart: `GET /vb.htm?ipcamrestartcmd` behind confirmation.
- Device web fallback: `/main.htm?SetNetPort`, `/main.htm?SetPlateDeviceIO`, `/main.htm?StorgeDeviceMana.htm`, `/main.htm?SetAlarm`, `/main.htm?PlatePictureView.htm`, `/main.htm?AddEditUsers.htm`, `/main.htm?Support`.
- AVS JSON: `POST /avsjson.php?channel=0` with `application/json` for verified getter/setter types; unsupported/failed responses produce web fallback, never a success message.
- Auth: verified HTTP calls may use optional HTTP Basic credentials plus a cookie jar. Whitelist camera sync first calls `GET /vb.htm?gethwinfo`, then posts the SDK-compatible Base64 AES-CTR body to `/login.php` with Basic auth and `application/x-www-form-urlencoded`; success requires HTTP 200, body `OK`, and a `Set-Cookie` header. Private BUS then uses the reconstructed frame/login sequence documented in `PROTOCOL_NOTES.md`. Never log credentials or response headers containing cookies.

## Data and security

- Room entities: Device, PlateRecord, WhitelistEntry, RuleDraft, ConfigDraft. Device carries a configurable BUS port (default 8131). Whitelist rows retain the last raw device payload and a sync state (`LOCAL`, `PENDING`, `SYNCED`, `FAILED`).
- Passwords: AES/GCM with Android Keystore key; optional “forget credentials”.
- Network: cleartext HTTP allowed only for explicit local-device configuration; no external telemetry.
- Files: SAF `CreateDocument`/`OpenDocument`; UTF-8 CSV with BOM for Excel compatibility.
- CSV headers preserve source vocabulary where known, including whitelist: `ID,车牌号码,是否启用,建档时间,过期时间,启用时间段,时间段,报警,车辆代码,车牌备注`.

## Validation rules

- IPv4 dotted quad, each octet 0–255; no leading-zero ambiguity.
- Port 1–65535.
- Gateway must be in the same subnet as the new IP when a mask is supplied.
- DNS may be empty or valid IPv4.
- Plate: 7–8 characters after trimming; reject comma, whitespace, and CSV formula prefixes.
- Time segments: start <= end; default 00:00:00–23:59:59.
- Video bitrate: source-derived 512–4999 or 100–4095 by rate mode; reject out-of-range values.
- OSD coordinates 0–100.
- Rule trigger gap >= 0; min plate width <= max plate width.

## Test plan

### Unit tests

- IPv4, subnet/gateway, DNS, and port validators.
- Plate/whitelist CSV escaping, formula injection rejection, UTF-8 BOM.
- JSON config round-trip and version migration.
- BUS frame limits/magic, response correlation, strict record types, and pagination termination.
- Private whitelist client against a loopback HTTP/raw-TCP mock; reject missing cookie, malformed login, bad frames, and failed readback.
- Network response parser accepts source-derived formats and rejects error bodies.
- Capability router selects direct vs web fallback correctly.

### Instrumentation/emulator

- Cold launch, add demo device, search, open detail.
- Add/edit/delete device with validation errors.
- Network draft save and apply against a local mock HTTP server.
- Whitelist add/edit/delete and CSV export/import.
- Whitelist private BUS login, paginated read, single-record merge/write, explicit full-list replacement, delete, and readback against the independent loopback mock.
- Plate record CSV import and detail.
- Rule draft validation.
- Theme switch, dark mode, 1.3 font scale, Back navigation.
- WebView fallback loads a local test page without crashing.
- Screenshots: phone light, phone dark, phone 1.3 font scale; tablet only if layout claims tablet support.

### Static gates

- `./gradlew testDebugUnitTest lintDebug assembleDebug`.
- No unresolved imports, no hardcoded secrets, no plaintext password persistence.
- APK installs with `adb install -r`.

## Acceptance

P0 is accepted when all unit/static gates pass, the APK installs and launches on the emulator, every bottom destination and primary local flow works, screenshots show no clipping at phone/dark/font-scale sizes, and the final report clearly states which functions are direct, local-only, or web fallback.
