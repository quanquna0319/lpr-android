# Product

<!-- impeccable:product-schema 1 -->

## Platform

android

## Stack

delegated: native Kotlin + Jetpack Compose + Material 3, selected for Android-native navigation, accessibility, camera/LAN tooling, and a single installable APK. Local persistence uses Room; settings use DataStore; HTTP uses OkHttp/Kotlin serialization.

## Users

Primary user: an installation or maintenance engineer doing single-device commissioning with an Android phone. The engineer may work beside the camera on the same LAN, needs fast access to status and common settings, and may not know the exact camera model. Batch operation is secondary, not the primary flow.

## Product Purpose

Provide an Android configuration companion for VZ license-plate-recognition all-in-one cameras represented by the supplied Windows tool. It should preserve the desktop tool's device-centric workflow—connect, inspect, configure, query, import/export—while making common field tasks faster and safer on a phone.

## Positioning

A capability-aware, local-first field tool: it keeps device inventory, drafts, validation, and exports usable offline, saves directly only through verified device interfaces, and falls back visibly to the camera's own web configuration instead of pretending an unsupported operation succeeded.

## Operating Context

- Field engineers connect the phone to the camera LAN, often by direct cable or a local access point.
- The desktop source defaults to device IP `192.168.1.100` and commonly uses the camera's embedded web pages.
- Device models and firmware vary. The user selected “不清楚 / 多型号”; capability detection is mandatory.
- The supplied Windows executable is PE32 i386 and depends on Windows DLLs; it cannot run as an Android library.
- Direct parameter saving is preferred where a protocol can be verified. Unsupported or unverified controls must open the corresponding device web page or remain read-only with an explanation.

## Capabilities and Constraints

Confirmed target capabilities:

- Device inventory, manual add/edit, LAN status, search by parking-lot name or serial number.
- Device connection details, capability summary, live-preview entry, manual trigger entry, restart and LED controls only when supported.
- Network configuration draft with IPv4, gateway/subnet, DNS, device name, and port validation.
- Local configuration editor for network, video/OSD, IO/serial, NTP, whitelist, and rules; validated JSON/CFG/CSV import and export.
- Plate-history browser with filters, detail image, manual correction draft, and CSV export.
- Whitelist CRUD with plate/time validation and CSV interchange.
- Embedded device-web fallback for advanced or unverified settings, user management, storage, logs, and firmware.
- Clear distinction among local draft, device-confirmed value, offline state, unsupported capability, and failed write.

Hard constraints:

- Never claim the Windows SDK/DLL runs on Android.
- Never store device passwords in plaintext. Use Android Keystore-backed encryption and allow forgetting credentials.
- Never issue a destructive device action without confirmation and a capability check.
- Do not fabricate protocol fields or success responses. Unknown device APIs remain web fallback.
- The APK must install and run on a phone emulator; core offline flows must be testable without a physical camera.
- Chinese is the primary UI language.

## Brand Commitments

- Product name: “一体机配置工具” with a compact “Android” identifier where useful.
- Chinese technical vocabulary should match the Windows tool where evidence exists: 网络参数, 输入输出, 存储管理, 基本配置, 车牌历史记录, 用户管理, 关于.
- No copied vendor logo or proprietary skin asset is required for this build.

## Evidence on Hand

- Original attachment: `/root/.dsh/attachments/v1/files/b3/b38544a53f2f800da2afe64c198559fc6f0d2c6b2d717b499f19f02680e8a06f/一体机配置工具1.2.1.53.zip`.
- Static analysis: `analysis/re/LPRConfigTool.ascii.txt`, `analysis/re/LPRConfigTool.pe.txt`, `analysis/re/cjk_strings.txt`.
- Recovered UI resources: `analysis/reference/skin/`.
- Confirmed desktop feature/control map from the supplied executable and recovered XML.
- No official public Android configuration SDK was found during research. Secondary protocol claims are not treated as verified.

## Product Principles

1. Field reliability before feature breadth: status, validation, and recoverability are visible.
2. Capability honesty: unsupported operations are hidden or explained, never simulated.
3. Local-first: drafts and exports survive network loss; passwords do not survive without protected storage.
4. Familiar Android operation: Material 3 structure, system Back, 48 dp touch targets, dark theme, and font scaling.
5. Safe writes: preview changes, confirm destructive actions, and report device-confirmed results separately from local saves.

## Accessibility & Inclusion

- Material 3 semantic roles, content descriptions, and focus order.
- Minimum 48 dp interactive targets and support for large font scale.
- Light and dark color schemes with accessible contrast.
- No color-only status indicators; pair color with text/icons.
