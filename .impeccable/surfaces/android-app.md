# Surface brief: Android field console

<!-- impeccable:surface-brief 1 -->

## Scope

- Primary target: `lpr-android` Android application, phone-first.
- Related targets: device detail, configuration editors, plate records, whitelist, rules, import/export, device web fallback.
- Visitor mode: Operate.
- Audience: field installation and maintenance engineers.
- Job: connect to a camera, understand its state, make a validated change, and verify the result.
- Action/task: single-device commissioning; multi-model capability awareness.
- Proof/content: live or probed device state, validated local drafts, explicit device-confirmed results, import/export receipts.
- Constraints: no Windows DLL execution; no fabricated protocol success; passwords protected; Chinese UI; Material 3.
- Unresolved: exact behavior of unprobed firmware families; advanced functions remain web fallback.

## Direction contract

THESIS: A device-first field console, not a dashboard of decorative metric cards. The roster is the working surface; every configuration action is attached to a real device and reports where the change was saved.

OWN-WORLD: Material 3 with the source tool's industrial blue identity. Cool paper-blue surfaces, deep blue primary actions, slate text, and a restrained amber reserved for warning or attention. Standard Android controls, 12 dp rhythm, tonal elevation, one consistent icon family. Dark mode uses blue-tinted charcoal rather than a flat inversion.

STORY: The engineer opens the app, sees which camera is available, adds or selects it, inspects connection and capabilities, edits a validated draft, then either applies a verified HTTP change or opens the exact device web page. At every step the interface distinguishes local, pending, confirmed, offline, and unsupported states.

FIRST VIEWPORT: Compact top app bar “一体机配置工具” with an Android badge; below it a connection summary strip and search field; the device roster occupies the main scroll area with name, IP, serial, status, and model. A single FAB adds a device. Five-destination bottom navigation keeps 设备, 识别, 白名单, 规则, 更多 persistent.

FORM: Device roster with persistent bottom navigation; chosen from the source tool's device-hub workflow and Android Operate conventions. seed: none (pinned) — “现场单机调试” and “尽量直接保存参数” pin the field-console structure.

FINISH: unreviewed and undocumented is unfinished; this build ends with the finish review, the verdict, DESIGN.md, and every shipping raster carrying its provenance

## Acceptance focus

- No decorative hero, gamification, or invented telemetry.
- Device status is textual and color-coded; empty states teach the next action.
- Local save and device apply are separate, explicit actions.
- Advanced/unverified operations open the device web UI with an explanation.
- Phone, dark theme, and 1.3 font scale captures must remain usable.
