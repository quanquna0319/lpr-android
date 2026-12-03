---
name: "一体机配置工具 Android"
description: "面向现场工程师的克制工业蓝 Material 3 车牌识别一体机配置控制台"
colors:
  industrial-blue: "#225C89"
  industrial-blue-dark: "#A9CBE5"
  industrial-blue-container: "#D6E6F2"
  industrial-blue-deep: "#001E31"
  industrial-blue-container-dark: "#0D466A"
  slate-ink: "#101C23"
  slate-charcoal: "#1D303A"
  slate-mist: "#DCE5EA"
  slate-paper: "#F5F8FA"
  slate-secondary-dark: "#B7C9D5"
  slate-secondary-container-dark: "#334651"
  slate-surface-variant-light: "#E7EEF3"
  slate-surface-variant-dark: "#334651"
  slate-muted-light: "#41535E"
  slate-muted-dark: "#BDCAD3"
  slate-outline-light: "#72838E"
  slate-outline-dark: "#87959F"
  slate-divider-light: "#C5D0D7"
  slate-divider-dark: "#41535E"
  signal-amber: "#8A5100"
  signal-amber-dark: "#FFB95C"
  signal-amber-container: "#FFDDB3"
  signal-amber-on-container: "#2D1600"
  signal-amber-container-dark: "#683D00"
  signal-amber-on-dark: "#492900"
  alert-red: "#BA1A1A"
  alert-red-dark: "#FFB4AB"
  alert-red-container: "#FFDAD6"
  alert-red-on-container: "#410002"
  alert-red-on-dark: "#690005"
  alert-red-container-dark: "#93000A"
  white: "#FFFFFF"
typography:
  titleLarge:
    fontFamily: "Android platform sans-serif"
    fontSize: "22sp"
    lineHeight: "28sp"
  titleMedium:
    fontFamily: "Android platform sans-serif"
    fontSize: "16sp"
    lineHeight: "24sp"
  bodyLarge:
    fontFamily: "Android platform sans-serif"
    fontSize: "16sp"
    lineHeight: "24sp"
  bodyMedium:
    fontFamily: "Android platform sans-serif"
    fontSize: "14sp"
    lineHeight: "21sp"
  labelLarge:
    fontFamily: "Android platform sans-serif"
    fontSize: "14sp"
    lineHeight: "20sp"
spacing:
  xs: "4dp"
  compact: "6dp"
  sm: "8dp"
  md: "10dp"
  lg: "12dp"
  card: "14dp"
  screen: "16dp"
  empty: "24dp"
  target: "48dp"
components:
  button-primary:
    backgroundColor: "{colors.industrial-blue}"
    textColor: "{colors.white}"
    typography: "{typography.labelLarge}"
    size: "{spacing.target}"
  button-outlined:
    backgroundColor: "transparent"
    textColor: "{colors.industrial-blue}"
    typography: "{typography.labelLarge}"
    size: "{spacing.target}"
  text-button:
    backgroundColor: "transparent"
    textColor: "{colors.industrial-blue}"
    typography: "{typography.labelLarge}"
    size: "{spacing.target}"
  card-device:
    backgroundColor: "{colors.white}"
    textColor: "{colors.slate-ink}"
    typography: "{typography.titleMedium}"
    padding: "{spacing.card}"
  status-chip-online:
    backgroundColor: "{colors.industrial-blue-container}"
    textColor: "{colors.industrial-blue-deep}"
    typography: "{typography.labelLarge}"
    size: "{spacing.target}"
  status-chip-offline:
    backgroundColor: "{colors.slate-surface-variant-light}"
    textColor: "{colors.slate-muted-light}"
    typography: "{typography.labelLarge}"
    size: "{spacing.target}"
  status-chip-checking:
    backgroundColor: "{colors.signal-amber-container}"
    textColor: "{colors.signal-amber-on-container}"
    typography: "{typography.labelLarge}"
    size: "{spacing.target}"
  status-chip-error:
    backgroundColor: "{colors.alert-red-container}"
    textColor: "{colors.alert-red-on-container}"
    typography: "{typography.labelLarge}"
    size: "{spacing.target}"
  field-outlined:
    backgroundColor: "transparent"
    textColor: "{colors.slate-ink}"
    typography: "{typography.bodyLarge}"
    size: "{spacing.target}"
  filter-chip:
    backgroundColor: "transparent"
    textColor: "{colors.slate-muted-light}"
    typography: "{typography.labelLarge}"
    size: "{spacing.target}"
  navigation-bar:
    backgroundColor: "{colors.white}"
    textColor: "{colors.slate-muted-light}"
    size: "{spacing.target}"
  info-banner:
    backgroundColor: "{colors.slate-mist}"
    textColor: "{colors.slate-ink}"
    typography: "{typography.bodyMedium}"
    padding: "{spacing.lg}"
  error-banner:
    backgroundColor: "{colors.alert-red-container}"
    textColor: "{colors.alert-red-on-container}"
    typography: "{typography.bodyMedium}"
    padding: "{spacing.lg}"
---

# Design System: 一体机配置工具 Android

## Overview

**Creative North Star: "The Field Instrument"**

这是一套为现场单机调试而生的视觉系统：像一台可靠的工业仪表，而不是营销仪表盘。设备台账是工作台，状态、参数与操作直接围绕真实相机组织。界面以 Android Material 3 为基础，用冷纸蓝背景、深工业蓝动作、石板色文字和克制的琥珀色提示建立清晰层级；信息密度可以高，但每一屏只突出一个主要任务。

应用采用原生 Compose 组件、中文技术词汇和熟悉的手势导航。顶部栏、列表、字段、对话框与底部导航遵循平台预期；没有装饰性主视觉、虚构指标或游戏化元素。浅色与深色是两套语义配色，不是简单反色。Android 12 及以上可选系统动态取色，默认关闭以保留工业蓝身份。

**Key Characteristics:**

- 设备优先：列表项直接呈现名称、地址、SN、固件与文字状态。
- 操作诚实：本地草稿、设备写入、离线、未检测与不支持必须可区分。
- 克制用色：蓝色承担主动作与在线状态，琥珀色仅承担检测中或注意事项。
- 触控优先：交互目标至少 48dp，关键表单支持大字体与系统返回。
- 平台原生：Material 3 语义色、标准图标、Snackbar 与确认对话框。

## Colors

蓝色与石板色构成仪表本体，琥珀色和红色只用于状态信号。所有静态色值以 frontmatter 为准；以下按使用角色解释，不另建色板。

### Primary

- **Industrial Blue** (`{colors.industrial-blue}`)：浅色主题的主按钮、主要文字链接与选中动作；来自 `Blue40`。
- **Pale Industrial Blue** (`{colors.industrial-blue-container}`)：在线状态芯片与主色容器；来自 `Blue90`。
- **Deep Instrument Blue** (`{colors.industrial-blue-deep}`)：浅色主容器上的文字，以及深色主题主色上的文字；来自 `Blue10`。
- **Dark-mode Industrial Blue** (`{colors.industrial-blue-dark}`)：深色主题的主按钮与主要动作；来自 `Blue80`。
- **Dark-mode Blue Container** (`{colors.industrial-blue-container-dark}`)：深色主题主容器。

### Secondary

- **Slate Charcoal** (`{colors.slate-charcoal}`)：浅色主题次级动作与深色表面；来自 `Slate20`。
- **Slate Mist** (`{colors.slate-mist}`)：浅色信息横幅、次级容器与深色主文字；来自 `Slate90`。
- **Cool Slate** (`{colors.slate-secondary-dark}`) 与 **Deep Slate Container** (`{colors.slate-secondary-container-dark}`)：深色主题次级动作和容器。

### Tertiary

- **Signal Amber** (`{colors.signal-amber}`)：浅色主题的琥珀信号色；来自 `Amber40`。
- **Signal Amber Dark** (`{colors.signal-amber-dark}`)：深色主题的琥珀信号色；来自 `Amber80`。
- **Amber Container** (`{colors.signal-amber-container}`) 与 **Amber Container Dark** (`{colors.signal-amber-container-dark}`)：检测中状态和需要注意的容器底色。

### Neutral

- **Slate Paper** (`{colors.slate-paper}`)：浅色背景；来自 `Slate95`。
- **Slate Ink** (`{colors.slate-ink}`)：浅色正文与深色背景；来自 `Slate10`。
- **White** (`{colors.white}`)：浅色卡片与字段表面。
- **Surface Variant**（浅色 `{colors.slate-surface-variant-light}`，深色 `{colors.slate-surface-variant-dark}`）：离线或未检测状态、次级表面。
- **Muted Slate**（浅色 `{colors.slate-muted-light}`，深色 `{colors.slate-muted-dark}`）：辅助说明、次要元数据。
- **Outline / Divider**（浅色 `{colors.slate-outline-light}` / `{colors.slate-divider-light}`，深色 `{colors.slate-outline-dark}` / `{colors.slate-divider-dark}`）：输入框描边与分隔线。

### Error

- **Alert Red**（浅色 `{colors.alert-red}`，深色 `{colors.alert-red-dark}`）：错误动作与字段错误。
- **Error Container**（浅色 `{colors.alert-red-container}`，深色 `{colors.alert-red-container-dark}`）：异常状态和行内错误容器。
- **On Error Container**：浅色 `{colors.alert-red-on-container}`，深色 `{colors.alert-red-container}`；深色错误主色配 `{colors.alert-red-on-dark}`。

### Named Rules

**The Signal Color Rule.** 蓝色不是背景装饰；它标记主动作、在线与选中。琥珀色不用于普通成功态或品牌装饰，红色不用于中性提示。

**The Text Status Rule.** 状态不得只靠颜色：在线、离线、检测中、异常、未检测均保留中文标签。动态取色开启后同样保留语义映射。

## Typography

**Display Font:** Android platform sans-serif（未声明自定义 FontFamily）  
**Body Font:** Android platform sans-serif  
**Label/Mono Font:** 无独立字体；车牌、IP、SN 与诊断信息沿用平台无衬线字体。

**Character:** 信息优先的中文无衬线排版。字号层级紧凑，标题与正文靠字重、颜色和留白区分，不依赖展示性大字。唯一明确的排版覆盖位于 `Theme.kt`；没有独立 `Type.kt`。

### Hierarchy

- **Title Large**（22sp / 28sp）：配置编辑页的设备标题等页面主标题。
- **Title Medium**（16sp / 24sp）：分区标题、设备名称、车牌与规则名称；列表项常叠加 `FontWeight.SemiBold`。
- **Body Large**（16sp / 24sp）：主要输入文本。
- **Body Medium**（14sp / 21sp）：默认说明、字段支持文字、列表正文与状态信息。
- **Label Large**（14sp / 20sp）：按钮、选择器标签与设备选择器提示。
- **Headline Small / Body Small / Title Small**：保留 Material 3 默认字号；代码仅复用角色，局部叠加半粗字重，未建立自定义尺寸。

### Named Rules

**The Compact Hierarchy Rule.** 页面标题从 Title Large 起步；不通过放大字号制造重点。列表名称使用 Title Medium，辅助信息降到 Body Medium 或 Body Small。

**The Scale-Safe Rule.** 使用 sp 与 Compose 文本自动换行，不截断 IP、SN 或错误说明。大字体下优先纵向扩展，不压缩 48dp 触控区域。

## Layout

手机采用单列工作流：Material 3 `Scaffold` 顶部栏承载标题与返回动作，内容区纵向滚动，主设备列表使用 `LazyColumn`。五个一级目的地——设备、识别、白名单、规则、更多——使用持久底部 `NavigationBar`；详情与配置子页隐藏底栏，并提供系统返回。

常规列表内容边距为 16dp，项目间距主要为 10dp 或 12dp；卡片内边距为 14dp。字段组使用 10dp 间距，对话框字段组使用 8dp。顶部检索框使用 16dp 水平、8dp 垂直留白。空状态与加载状态使用 24dp 留白，空状态图标为 40dp，加载指示器为 22dp。

**The Working List Rule.** 首屏空间优先给设备台账与检索，不放装饰性主视觉或大号指标卡。配置页将设备名、地址与状态放在表单之前，警告紧邻受影响操作。

**The Reachable Action Rule.** 主要添加动作使用 FAB，表单主次动作全宽排列；危险或不可逆操作必须进入确认对话框。交互目标不小于 48dp，图标按钮仍保留内容描述。应用未定义平板分栏或 Web 断点，当前文档不虚构断点。

## Elevation & Depth

系统没有自定义阴影或 elevation token，也未在业务卡片上设置阴影。层级主要由语义表面色、12dp 间隔、细分隔线以及 Material 3 控件自身状态表达：白色设备卡片位于纸蓝背景上，信息横幅使用次级容器，错误卡片使用错误容器。不得通过添加投影制造卡片层次。

**The Tonal Depth Rule.** 静态表面靠色相与明度分层；只有 Material 3 原生控件在菜单、对话框或按下状态提供其框架默认深度。

## Shapes

应用没有覆盖 `MaterialTheme.shapes`，也未使用自定义圆角形状；按钮、卡片、字段、芯片和对话框保持 Material 3 默认形状语言。信息横幅明确引用 `MaterialTheme.shapes.medium`。`DevicesScreen.kt` 中的 `RoundedCornerShape` 导入未参与实际造型，不作为圆角证据。

**The Native Silhouette Rule.** 不引入异形卡片、斜切、描边徽章或装饰性裁剪。设备状态用标准 AssistChip 轮廓，主要操作用标准按钮轮廓。

## Components

### Buttons

- **Shape:** Material 3 默认全圆角按钮，无项目自定义覆盖。
- **Primary:** `Button` 使用 primary / onPrimary；配置编辑器用于“保存草稿”，全宽，至少 48dp 高。
- **Secondary:** `OutlinedButton` 使用透明表面与 primary 描边/文字，用于“读取设备”“保存到设备”“导入 CSV”等次动作。
- **Text:** `TextButton` 用于清除筛选、取消、重试与对话框确认；破坏性确认沿用标准对话框文字按钮，不伪装成普通主按钮。
- **State:** 保留 Material 3 的按下、聚焦、禁用与加载语义；忙碌时表单字段和相关操作禁用。

### Chips

- **Style:** 状态使用禁用 `AssistChip`，容器色与文字色由状态语义对提供。
- **State:** 在线 = primaryContainer/onPrimaryContainer；离线与未检测 = surfaceVariant/onSurfaceVariant；检测中 = tertiaryContainer/onTertiaryContainer；异常 = errorContainer/onErrorContainer。设备与主题选择使用可交互 `FilterChip`，选中态由 Material 3 管理。

### Cards / Containers

- **Corner Style:** Material 3 默认卡片圆角。
- **Background:** 设备、记录、白名单和规则卡片使用 surface；信息与错误卡片使用语义容器。
- **Shadow Strategy:** 无自定义阴影，见 Elevation & Depth。
- **Border:** 不添加项目自定义边框；分隔依靠背景色与间距。
- **Internal Padding:** 列表卡片 14dp；行内横幅 12dp；常规列表间距 10dp，配置组间距 12dp。
- **Behavior:** 整张设备卡可打开详情，右侧网页、编辑、删除和详情图标按钮各有独立内容描述。

### Inputs / Fields

- **Style:** `OutlinedTextField` 全宽，Material 3 默认描边与圆角，标签置于字段内。
- **Focus:** Material 3 默认聚焦描边，不添加发光环。
- **Error / Disabled:** `isError` 与 supportingText 同时呈现字段问题；busy 或能力不足时禁用。下拉字段为只读输入框加 ExposedDropdownMenu。

### Navigation

- **Style:** 一级页面使用五项目 NavigationBar，图标采用 Material Symbols 的 Outlined 图标；选中态由 Material 3 管理。
- **Mobile treatment:** 详情页使用带“返回”内容描述的 TopAppBar 返回按钮，底栏隐藏；重复点击一级目的地不堆积栈。

### Notices & Feedback

- **Info Banner:** secondaryContainer / onSecondaryContainer，12dp 内边距，信息图标与文字保持 10dp 间隔。
- **Inline Error:** errorContainer / onErrorContainer，保留错误图标与可选“重试”。
- **Progress / Empty:** 线性进度用于表单忙碌；空状态为 40dp 图标、标题、说明与可选下一步动作，不使用插画或装饰。
- **Snackbar / Dialog:** 保存成功使用 Snackbar；删除、清除数据和写入设备使用确认对话框，正文说明影响范围。

### Named Rules

**The Separate Writes Rule.** “保存草稿”与“保存到设备”必须保持独立、可见。任何设备结果都不得用本地保存提示代替。

**The Explain the Fallback Rule.** 能力未知或不支持时，说明原因并提供设备网页入口；不可只留一个失效按钮。

## Do's and Don'ts

### Do:

- Do 使用 frontmatter 中的语义色，让浅色、深色和动态色共享同一状态含义。
- Do 用文字与图标共同表达在线、离线、检测中、异常和未检测。
- Do 为图标按钮提供内容描述，并保持至少 48dp 的交互目标。
- Do 将本地草稿、设备写入、能力未知与失败分成不同的文案和状态。
- Do 让错误信息靠近相关字段或操作，并给出可执行的下一步。

### Don't:

- Don't 添加装饰性主视觉、虚构遥测、渐变横幅或游戏化元素。
- Don't 单独用颜色表示设备状态，或把琥珀色当作普通成功色。
- Don't 用本地保存成功提示冒充设备写入成功。
- Don't 为设备卡片、字段或按钮发明项目自定义阴影、圆角或字体。
- Don't 删除失败原因、确认步骤或网页兜底入口。
- Don't 在启用动态取色时丢失“未检测”“不支持”与错误之间的语义区别。
