# endmce — end Modular code editor

安卓平台 · Rust 内核 · 彩色单色扁平化 UI 的模块化代码编辑器（当前版本 **pn60**，包名 `com.endmce.app`，minSdk 26 / targetSdk 36，arm64-v8a + x86_64）。

> 定位：像 MT 管理器那样「文件管理 + 代码编辑」一体的移动端工具，但内核从第一行起就按
> **最高性能** 与 **最低错误率** 设计：文本、撤销、增量语法高亮、查找、编码转换全部在 Rust 中完成，
> UI 只负责渲染与输入。

---

## 一、pn1 已实现功能

| 模块 | 功能 |
| --- | --- |
| 主界面路径栏 | 主界面上方显示当前文件夹路径芯片（等宽单行省略）：**点击打开「跳转到路径」弹窗**（可输入任意绝对/相对路径、`~` 工作区、`file://` 或 `zip!/内部路径` 并跳转，失败内联报错不关闭），**长按复制完整路径**（提示「已复制路径」）；原品牌头部与「操作目录」栏移除（pn17 起无导入文件入口） |
| 快捷文件夹 | 位于左上角抽屉的「快捷目录」区：`RW mods`（Rusted Warfare 模组目录）、`TIM 下载`（优先 `Tencent/TIMfile_recv`，保证可直接读取；缺失时回退 `Android/data/com.tencent.tim/...`）、`QQ 目录`（优先 `Tencent/QQfile_recv` → `Tencent/MobileQQ`，回退 `Android/data/com.tencent.mobileqq/...`）；点击即设为操作目录并展开定位 |
| rwmod / ZIP 文件夹 | `.rwmod`（及 `.zip`）在文件树中作为可展开的「RW 模组包 / 压缩包」虚拟文件夹：逐层浏览内部目录/文件；`.ini`/`.txt` 等文本可直接打开编辑（缓存副本，标题保留原名），保存时原子重打包写回压缩包；内部文件支持新建、重命名、删除、属性查看、图片/音频/视频预览与 endpix 编辑；每次保存自动在包内保留 `<entry>.bak` |
| `.bak` 自动备份与复原 | 保存被编辑的文件时自动生成 `<文件名>.bak`（普通文件保存前快照、Android/data 经高权限桥先写备份、压缩包内保存时写入 `<entry>.bak` 条目、endpix 编辑返回写回时同样备份）；备份文件在文件树中正常显示，**单击 `.bak` 弹出「复原备份」确认框**（长按菜单也有「复原备份」），确认后把备份内容写回原文件并关闭旧标签/刷新列表 |
| 文件冲突处理 | 复制 / 移动到已有同名项目的目录、或重命名到已存在的名字时，不再直接失败：弹出冲突对话框展示目标路径与说明，提供 **取消 / 保留两者（自动改名 `name (1)`）/ 覆盖（替换已有项目）** 三种处理；覆盖前会关闭目标下已打开标签；压缩包内条目冲突同样适用 |
| 文件管理操作 | 文件/文件夹长按菜单：打开、**复制到… / 移动到…**（内置文件夹选择器：上一级/进目录/确认）、重命名、**分享**（FileProvider + 系统分享面板，受限文件自动复制到缓存）、**添加/移除书签**、**属性与详细**（名称/路径可点击复制/类型/大小/修改时间/权限/隐藏/状态/子项数）、删除（确认，含已打开标签提示） |
| 左侧抽屉（存储位置 / 快捷目录 / 书签，pn17） | 主界面左上角按钮从左侧滑出「位置与书签」抽屉（304dp + 遮罩 + 柔和投影，返回键/遮罩/✕ 关闭）：① 存储位置：应用工作区、内部存储、存储卡（已授权且挂载时），当前目录高亮，未授权时行尾显示锁 +「未授权」并引导开启全部文件访问；② 快捷目录：RW mods / TIM 下载 / QQ 目录（点击异步定位并展开滚动）；③ 书签：显示书签文件/文件夹（类型徽标/路径），点击跳转（文件夹设为操作目录，文件直接打开）；**左滑露出红色删除按钮**；**长按上下拖动调整顺序**（拖动中高亮/放大）；书签持久化到 SharedPreferences（Base64 编码） |
| Android/data 强制读取（Android 11–17+） | `core/PrivilegedFs` 高权限桥：优先 Root（`su -c`），否则 Shizuku（`Shizuku.getBinder()` + `IShizukuService.newProcess`，shell UID 2000）；`Android/data`、`Android/obb` 的列表/读取/写入/建删/改名/复制/移动/stat 全部可走该桥；文件树受限目录显示「受系统限制 · 点击授权 Root / Shizuku 访问」，点击尝试申请 Shizuku 授权并提示；受限文本/媒体文件打开时经桥读入缓存副本进入编辑器/播放器，保存时写回原路径（复制/移动/分享/属性同样支持） |
| 展开式文件树 | 「应用工作区」+「内部存储」（`/storage/emulated/0`，有存储卡时自动追加）双根；点文件夹展开 / 收起并同时设为「操作目录」；层级参考线、旋转箭头、当前目标高亮；从编辑页返回时保留滚动位置与展开状态（已授权时工作区默认折叠，内部存储展开） |
| 全盘管理 | 申请「所有文件访问」权限（Android 11+ 跳系统「管理所有文件」页，Android 8–10 走运行时存储权限）；授权后可浏览 / 新建 / 重命名 / 删除 / 编辑共享存储上的全部文件（`Android/data`、`Android/obb` 等系统受限目录除外）；新建文件 / 新建文件夹都落在当前「操作目录」；长按目录可就地新建 / 重命名 / 删除 |
| 多标签编辑 | 点亮文件打开为新标签，标签栏切换 / 关闭；已打开文件再次点击直接切换；未保存修改有醒目指示与关闭确认 |
| 编辑页文件夹侧栏 | 在代码区**从屏幕左边缘向右滑动**滑出简化文件夹树（304dp 侧栏 + 半透明遮罩，260ms 滑入动画）：只显示文件夹/文件/类型色点，目录可点开展开/收起，当前文件高亮并自动滚动定位，已打开标签带蓝点；点文件直接切换编辑（未打开则新开标签），点击遮罩 / 右上角 ✕ / 返回键收起 |
| 语法高亮 | 增量（逐行状态机 + 行缓存）：Rust、Kotlin、Java、JavaScript、TypeScript、JSON、Python、C、C++、C#、Go、Shell、TOML、YAML、HTML、XML、Markdown、**Rusted Warfare Shell（默认装配 `.Rw_Shell.mtsx`，`.ini` / `.txt` / `.template`）**、纯文本；编辑只重算受影响行及之后的状态 |
| 模组代码补全 | 读取 NDT-CT 代码表「单位代码」生成 `assets/rw_codes.tsv`（1113 条：23 节 / 940 键 / 144 表达式 / 6 特殊值）。在 `.ini` / `.txt` / `.template` / `mod-info.txt` 中输入 ≥2 字符（中文 1 字符起）或 `[` 弹出补全候选：**支持中文补全**（输入「价格」→ `price 价格`、`reclaimPrice 回收价格`…，按代码表翻译/描述匹配，选中后替换为对应代码）；单行极简列表（代码 + 中文译名，紧凑行高 20dp、上下内边距 2dp、圆角 8dp、字号 12/10sp、与光标行间距 2dp），默认显示在光标下方（下方不足才翻到上方）、6 行可视 + 拖动/Fling 滚动 + 滚动条；**输入容错**——非编辑刷新（键盘/候选栏高度变化触发 `onSizeChanged`、字号变化、元数据同步等）不再关闭弹窗，持续输入/退格/前删都会刷新候选，只有明确移动光标、点击、选区、撤销/重做、双指缩放、切标签或失去焦点才收起；点按候选或回车插入（键插入 `key: `，函数插入 `foo()` 且光标进括号，节插入 `[section]`）；菜单「模组代码补全」可开关并持久化 |
| 设置 / 在线更新 | 主界面右上角子菜单「设置」对话框：显示版本、**GitHub Releases 在线更新**（与 endpix 同套内置更新流程：检查更新 → 发现新版本 → 下载更新 → 立即安装）、「自动检查更新」开关（默认开，启动时静默检查）；**全程不弹窗**，检查/下载/安装状态只在设置页内显示。更新源固定仓库 `rtjmjs-a11y/endmce-native` + 固定资产 `endmce_native_latest.apk`；下载到 `files/update/endmce_update.apk`，状态全部落盘（tag/url/size/sha256/已下字节）：直连 GitHub + ghfast/gh-proxy/ghproxy 镜像测速排序、HTTP Range 精确续传、20s 低速换线、3 分钟无进度/15 分钟总时长兜底、下载中持有 PARTIAL_WAKE_LOCK、完成校验大小/包名/SHA-256 后经 FileProvider 交给系统安装器；退后台/进程被杀再回来可继续下载或直接「立即安装」；Release 由正式 release keystore（`keystore/endmce-release.jks`，不进 git）签名 |
| 应用内媒体打开 | 点文件树里的**图像 / 音频 / 视频**直接在 app 内打开（不再走文本内核报二进制错误）：图像查看器（`ImageDecoder`/BitmapFactory，超大图自动降到 ≤4096px，GIF/动图可播放，双指捏合缩放、单指拖动、双击 2.5×/还原）；**图像查看器右上角「endpix 编辑」**：把图片复制到 `Download/endmce_bridge/` 暂存文件并以新任务窗口启动 endpix 编辑；endpix 设置→导出与保存里出现「保存返回到 endmce」，保存后自动写回原文件（含 Android/data 经高权限桥/工作区私有文件）、回到 endmce 并刷新查看器；音频播放器（`MediaPlayer`，播放/暂停、进度条拖动、时长/位置显示、播完重播）；视频播放器（`TextureView + MediaPlayer`，保持原比例居中、播放/暂停、进度条拖动、点击画面切换、时长显示）；顶部统一媒体栏（类型徽标 + 文件名 + 类型/大小/目录）；硬件返回键回到文件列表 |
| 行下小字注释（整行结果 + 宏） | 每行下方小字综合显示**整行代码含义/结果**：属性翻译（冒号前）+ 值/逻辑/函数翻译（冒号后）；支持 `@define`/`@global` 局部/全局宏定义行（`局部变量 localEffect = boom` / `全局变量 targetEffect = pop`）、`${NAME}` 展开与变量引用说明、`${section.key}` 值引用（`核心.价格` + 已填值）、`${a + b * c}` 算术/函数表达式翻译、`%{…}` 动态表达式翻译；文档级宏/节键值上下文按 revision 缓存（≤600K 字符）。**输出只保留 `·` 之前的内容**（不显示 `·` 及其后的描述摘要/附加注记）；注释文字锚定在代码内容左缘（本地 x=0），随代码一起左右滚动，不再固定在屏幕左侧。 |
| ROOT: 文件引用 | 代码中的 `ROOT:相对路径` 显示**蓝色下划线**；**长按该路径**弹出菜单：「跳转至相应文件」（按当前文件目录→逐级上级目录解析并打开/切换标签）与「复制路径」；菜单也支持未找到时禁用 |
| 右侧快捷代码表 | 在代码区**从屏幕右边缘向左滑动**滑出右侧「代码表」侧栏（328dp + 遮罩，260ms 动画；菜单「代码表」亦可打开）：展示**内置默认装配代码表**（`assets/rw_codes.tsv`，1235 行 = 23 节 / 940 唯一键位（另 122 条分节上下文重复键位）/ 144 表达式 / 6 特殊值；带 scope 列与完整描述，含翻译/类型/描述），顶部搜索框可按代码/翻译/描述/类型实时过滤 |
| 行下小字注释（旧说明） | 模组代码文件（`.ini` / `.txt` / `.template` / `mod-info.txt`）每行代码下方自动显示低对比度小字注释（不遮挡代码行）：① 代码表翻译——`[core]`→`节：核心`、`name:`→`名字`、`techLevel:`→`科技等级`、`maxAttackRange:`→`攻击距离`、`self.isMoving()`→`自身在移动`；② 布尔逻辑翻译——`if`→如果、`and`→和、`or`→或者、`not`→非、`then`→则、`else`→否则、`true/false`→真/假、`<=`/`>=`/`<`/`>`/`==`/`!=`/`&&`/`||`/`!` 与已知逻辑函数（如 `condition: $hp < 50 or $ammo >= 10` → `$hp 小于 50 或者 $ammo 大于等于 10`，`isLocked: true` → `锁定：真`） |
| RW 单位代码实时检查（pn12，按官方 APK 校准） | `ui/RwValidator.kt` + `ui/RwCompletion.kt` + `assets/rw_codes.tsv`：每次编辑（revision 变化）后台重新校验整个 `.ini` / `.template` / `mod-info.txt`（普通 `.txt` 仅在含已知识别节时校验）。**代码表**由 `tools/gen_rw_completion.py` 重新生成：1235 行（23 节 / 940 唯一键位 + 122 条分节重复键位 / 144 表达式 / 6 特殊值），新增第 8 列 `scope`（`core`、`action_NAME|hiddenAction_NAME`、`leg_#|arm_#` 等）与完整不截断描述；查键按当前 `[节]` 上下文优先解析（如 `drawType` 投射体=integer、效果=enum，`isLocked` 核心=boolean、可建造/行动=LogicBoolean，`frame` 贴花=LogicNumber，`addResources` 可建造=price(s)、行动=资源设置）。**按 RW 1.15 APK 内置代码校准报错类型**（解析 `assets/units` + `assets/builtin_mods` 共 134 个代码文件、20,238 行；并解析 `classes.dex` 解析器消息与 NDT-CT 注意事项）：① 节格式/空节/未知识别节；② 缺少冒号/代码名/未知代码名/代码不在节内；③ 值缺失（字符串/单位引用等允许空值，数值仍报错）；④ 类型校验：integer / float（可带 `s`/`ms` 后缀）/ time（`0s`、`1.5`、`250ms`）/ boolean 与 LogicBoolean（`true`/`false` 或 `if …` 条件）/ color（`#RGB`/`#ARGB`/`#RRGGBB`/`#AARRGGBB` 与 Android 颜色名 `white`/`red`…）/ price(s) 与资源设置（数值、`资源=值`、`资源:值`、`,`/`|` 分隔、flag 范围 `1-10`）/ enum 按完整描述选项（支持列表与 `func(withTag=x)` 复杂参数）/ LogicNumber 表达式；⑤ 旧式内联键 `action_N_*` / `canBuild_N_*` / `animation_TYPE_*` 自动解析到对应节键类型；`@define`/`@global` 宏定义校验（数字开头、非法字符、缺值、禁止嵌套宏引用）与 `${…}`/`%{…}` 平衡；⑥ `[comment_*]` 节内容完全忽略（任意文本不再误报）；`"""…"""` 多行字符串/注释与未闭合检查，三单引号 `'''` 提示游戏不支持；⑦ 语义：`strictLevel` 0/1 与 `strictLevel:1` 同节重复代码、核心 `techLevel` 1–3、单位名不能为 `self` / `self.` 开头、`copyFrom` 路径不能含 `..`、`IGNORE` 豁免；⑧ 结构：`()`/`[]`/`{}` 配对与引号/反引号闭合（仅真实代码/逻辑值，字符串/名称/路径不检查）；逻辑只使用代码表 `if`/`and`/`or`/`not` 操作符，并新增逻辑表达式顶层单个 `=` 提示（命名参数 `f(x=1)` 合法）。错误区间红色覆盖 + 行号变红 + 右下角 `ui/RwDiagnosticsPanel.kt` 列表实时更新。回归验证：`tools/rw_selftest/run.py` 77 个正反例全过、官方 APK 134 文件 0 误报；`tools/rw_apk_audit.py` 解析官方代码 0 未知节/0 未知键 |
| 音频信息展开布局修复（pn13，m4 设计） | 音频查看器不再用「weight(1f) 舞台 + 底部信息卡」的挤压布局，改为**固定顶栏 + 整页纵向滚动（AudioPage）**：AudioStage 保持自然完整高度（唱片/波形/文件名/实际格式/进度条/播放控制/音效转换按钮均不再被压扁或隐藏），MediaInfoCard 位于播放器下方同一条滚动流中；折叠时通过 `heightIn(min = 视口高 - 45dp)` + 摘要栏仍贴底，视觉与原布局一致；展开时 stage 最小高度 220ms 收到 0，`LaunchedEffect` 等卡片展开动画完成后自动 `animateScrollTo(maxValue)`，让 8 个字段 + mismatch 提示 + 完整路径一次完整可见，收起时自动滚回顶部。图片/视频查看器布局未改动 |
| 创意应用图标「星盘笔尖」（pn14，m4 设计） | 全套重做应用图标，概念：金色钢笔尖居中（对应编辑器笔尖形选区光标），笔尖气孔化作米金四芒星、笔缝连到星芒——「星是笔写出来的」；两侧花括号 `{ }` 代表模块化代码，整体落在暗金星盘刻度环上——「用笔尖当指针，在星盘上写模块化代码」。配色：笔尖 #D9B56A / 星芒 #F2E4C4 / 花括号 #C7B183 / 暖黑背景 #1B1610→#0B0907 径向微亮 + 低对比金刻度环/偏心圆/散星；Python+PIL 16× 超采样、预乘 alpha + LANCZOS 缩放。产出完整自适应图标资源：mipmap-{mdpi..xxxhdpi}/ic_launcher{,_round,_background,_foreground,_monochrome}.png（foreground 带柔和底部投影、monochrome 纯白镂空无阴影）、`mipmap-anydpi-v26/ic_launcher.xml` 与新增 `ic_launcher_round.xml`、manifest roundIcon 指向 ic_launcher_round；移除旧 `</>` 矢量图标。真机 vivo V2314A 应用抽屉验证圆形遮罩下笔尖/星芒/花括号清晰可辨，与 endpix 图标同级别的新意与质感 |
| 编辑器点击/QQ 输入法键盘可靠性（pn15） | 修复点击代码区后键盘偶发不展开：① 旧 `ACTION_UP` 用固定 `eventTime-downTime < 350ms` 判定点击，而设备长按超时为 400ms，按得稍慢（350–400ms）会落入死区：既不移动光标也不弹键盘，再慢则触发长按选词；改为 `longPressFired` 标志判断，任何未拖动且未触发长按的抬手都按点击处理（慢按也落光标并弹键盘）。② 旧 `handleTap()` 在 `requestFocus()` 后立刻 `imm.showSoftInput(SHOW_IMPLICIT)`；QQ 输入法等在焦点/窗口焦点尚未落地或刚切换时可能忽略请求。改为 `showKeyboard()` 下一帧请求并最多重试 3 次（未获焦点/窗口失焦时 60ms 重试、`showSoftInput` 返回 false 时 70ms 重试），`onWindowFocusChanged(true)` 时补发；新触摸/取消/失焦/分离视图时取消待发请求；`handleTap` 在光标映射暂不可用时也先聚焦并请求键盘。真机 QQ 输入法验证：150ms/360ms 点击均落光标并展开键盘；返回隐藏 ↔ 再点 5 次循环稳定；QQ 键盘自带收起箭头隐藏后再点正常展开；450ms 长按仍选词（不误弹键盘），之后点击恢复；Home 返回后点击正常；输入文字期间键盘保持展开 |
| 浮动 UI 紧凑化 + 行距收紧（pn16，m4 设计） | 按反馈把「代码检查 / 待填入 / 自动填充」三处悬浮 UI 全部缩小并理顺，同时收紧代码行与行下注释间距：① 代码检查 `RwDiagnosticsPanel` 宽 296→244dp（min 220→168）、列表高 148→108dp、标题栏 36→30dp、折叠胶囊 34→28dp、标题/行字号 13/12.5→11.5/11sp、L 徽标 11→10sp、内边距整体缩小；新增 `visible` 参数带 140ms 淡出/180ms 淡入。② 待填入 assist 面板宽 336→264dp、pad 9→6.5dp、预览 30→24dp、开关行 26→22dp、chip 24→20dp、字号全面降 1–1.5sp、折叠高约 80→63.5dp；展开选项区封顶 92dp（约 4 行）并可拖动/Fling 滚动（1.5dp 细滚动条），小屏/键盘时按剩余高度自动收缩，不再无限长遮屏。③ 自动填充/代码补全 popup 5 行×17.5dp（原 6×20，总高 124→91.5dp）、宽屏幕 56% 夹 180–236dp（原 70%/min210）、字号 12/10→11/9.5sp、圆角/内边距/滚动条同步缩小，拖动/Fling/点选保留。④ 「待填入」只要在屏（折叠或展开）就隐藏代码检查悬浮面板（错误红字仍在），两者不再叠在右下；待填入消失后代码检查淡入回来。⑤ 行距：`baseLineHeight` 1.5×字号→max(1.32×字号, fontMetrics 行盒×1.04)，注释字号 0.68→0.65×（8.5–12sp），`annotationHeight` 由 1.5×注释字号→fontMetrics 行盒×1.10 与字号×1.15 取大（上限旧值）；默认 14.5sp 开注释时每行约 36.6→31dp、关注释约 21.8→19.1dp，不裁字不重叠且所有定位逻辑仍用 lineHeight/baseLineHeight |
| 文件浏览器导航重做（pn17，m4 设计） | 按反馈重做主界面：① **新顶栏**（52dp）：左上角三横线按钮打开左侧抽屉；中间当前路径芯片（点击打开「跳转到路径」弹窗，长按复制路径，右侧铅笔提示可点）；右上角竖三点打开子菜单（`FlatGroupMenuDialog`，endpix 同款底部柔和阴影）。**移除**原工具栏（导入文件/书签/刷新/设置）与快捷目录横条；不再有任何「导入文件」入口。② **左侧抽屉**（`BrowserSideDrawer.kt`，304dp、从左侧滑入 260ms/滑出 220ms + 遮罩 + BackHandler）：分为「存储位置」（应用工作区 / 内部存储 / 存储卡，未授权显示锁 + 未授权；当前目录金色高亮 + 左侧金条）、「快捷目录」（RW mods / TIM 下载 / QQ 下载，异步定位）、「书签」（沿用点击跳转、左滑删除、长按拖动排序，行底色改为不透明修复红色删除按钮透出）；抽屉内边距与圆角对齐现有黑金主题。③ **跳转到路径弹窗**（`BrowserPathDialog.kt`）：自动聚焦单行等宽输入框（初始为当前路径、清除 ✕、IME Go）；`AppState.jumpToPath` 支持绝对路径、相对当前目录、`..`、`~` 工作区、`file://`、`/sdcard` 别名归一化、`zip!/内部路径` 与归档文件本身；目录展开祖先并滚动定位，文件直接打开；失败在输入框下方红色内联报错且弹窗保持。④ **右上角子菜单**：刷新 / 排序方式（二级页：名称/大小/修改时间/类型 + 升序/降序，当前项打勾「当前」）/ 设置；排序持久化到 prefs（`browserSortField`/`browserSortAsc`），文件夹始终在前，文件按所选字段与方向排序，变更后清缓存重建树。⑤ 新增 `IconKind.Menu/Sort/Storage/SdCard` 扁平手绘图标；`AppState` 新增 `BrowserPlace`/`browserPlaces()`/`openBrowserPlace()`/`FileSortField`/`setFileSortField`/`setFileSortAscending`/`fileSortLabel()`/`jumpToPath()`，`activeDirTarget` 兼容压缩包容器路径 |
| 文件浏览器详细/显示选项（pn18，m4 设计） | 右上角子菜单新增「详细」→ 新 `BrowserDetailsDialog.kt`（`FlatDialog` 16dp strong 投影）：显示当前文件夹名称 / 路径（点击或长按复制）/ 类型 / **创建时间** / 修改时间 / **递归大小** / 项目统计（文件数 · 文件夹数）/ 权限 / 隐藏；详情由 `AppState.loadActiveDirDetails()` 在 IO 线程异步读取（离开弹窗自动取消；不可访问或压缩包内显示「—（不可用）」）。创建时间优先取 MediaStore `DATE_ADDED`（批量 `_data IN` 查询，共享存储上 mtime 改变后仍保留），回退 `Os.lstat` ctime；Android FUSE/statx 不提供 birth time，故为设备可用的最佳创建时间。文件夹递归大小/计数用异步遍历（上限 8 秒/20 万项/深度 64，超时或遇到不可访问子树返回 `complete=false`，UI 显示「≥」+「统计未完成」提示）。**列表显示选项**：5 个可切换字段（大小 / 创建时间 / 修改时间 / 类型 / 项数；默认 大小✓ 创建时间✓ 修改时间☐ 类型☐ 项数✓），两列 tile 带勾选与适用提示，点击立即持久化（prefs `rowDetailSize/Created/Modified/Type/Count`）并清缓存重建文件树，弹窗不关闭；支持「恢复默认」。列表行右侧 meta 按选项生成（如 `3.9 KB · 建 12-25 02:00`、`文件夹 · 3 项 · 建 12-25 02:00`，保留旧 meta 宽度紧凑风格，权重 0.6→0.95 适配更长内容；压缩包不再默认加「压缩包 ·」前缀；隐藏文件扩展名修正）；展开目录先预热子缓存使首屏即显示项数。长按「属性与详细」`FilePropertiesDialog` 同步改异步 `loadDetails(file)`：新增创建时间、文件夹递归大小/项目统计、「≥/统计未完成」提示，保留权限/隐藏/状态；普通文件保持文件大小。 |
| 文件管理器专属星盘背景（pn19，m4 设计） | 按原参考图重做**仅文件管理器**使用的动态星盘背景（`ui/FileManagerBackground.kt`，841 行；不改变文件管理器顶栏/抽屉/文件树/底栏/弹窗等任何布局与控件，编辑器/媒体页背景保持原样）：星盘圆心/中轴严格位于 `FileBrowserScreen` 可视区域正中（`cx=width/2, cy=height/2`，修复旧版 `24%` 左偏），半径 `0.48×min(w,h)` 主环完整可见；内容大幅细化：外缘双线+360°四级刻度（1°/5°/10°/30°）+2°细刻度带+240 点环+十二宫分隔/罗马数字 I–XII、0.80R Rete 环/72 刻度/12 弧形指针、偏心黄道环+equant 偏心圆+双虚线行星轨+照准仪、完整黄道十二星座（Aries…Pisces 真实感折线与三级星等、亮星四芒星芒、斜体衬线英文标签）、16 芒分面中心罗盘+72 点阵射线+120 细刻度、三层星野（150 微尘/46 中星/26 闪烁星）+中心金晕+暗角、偶发细长流星；外圈 1.1°/s、Rete -0.72°/s、星座 0.12°/s 慢转，密集层一次性录制仅更新 `rotationZ`（~30fps），闪烁层 ~15fps 重绘，不拦截触摸。`FileBrowserScreen` 根 Box 最底层绘制新背景，Column 遮罩由 55% 降至 20%（`0x33070605`）让背景清晰可见且文字可读；`AppRoot` 在 browser 页跳过全局旧背景避免叠加。真机 pn19 验证：背景居中、圆形刻度/十二星座/中心罗盘清晰精致，文件列表/路径/meta 仍清晰可读 |
| 快捷目录 QQ/TIM 跳转修复（pn20） | 修复左侧抽屉「TIM 下载 / QQ 下载」点击看似跳转但文件树不滚动/不高亮的问题：① 根因是机器存储 FUSE 大小写不敏感而真实目录名为小写 `tencent`，快捷目录候选写 `Tencent` 仍能 `File.exists()`，但路径与文件树真实节点路径大小写不一致，`ensureExpandedChain`/`scrollToPath`/当前行高亮全部失配；新增 `resolvePathCaseInsensitive()`（从 primary/workspace 锚点逐级大小写不敏感匹配真实目录项，支持 Android/data 高权限列表）用于 `computeQuickFolders()`、`resolveQuickFolderPath()`，抽屉显示与跳转都使用真实大小写路径；`rebuildTreeAsync` 滚动目标增加忽略大小写兜底匹配，滚动重试 10×35ms→30×40ms 适配大列表布局。② QQ 快捷目录改名「QQ 下载」，移除会误命中 QQ 数据目录的 `Tencent/MobileQQ` / `Tencent/TIM` 兜底项，候选顺序优先 `QQfile_recv`/`MobileQQ/QQfile_recv`/`Android/media/...` → `Download/QQ`；TIM 候选补充 `Tim/TIMfile_recv` 等。真机 pn20 验证：抽屉显示 TIM 下载 `/storage/emulated/0/tencent/TIMfile_recv`、QQ 下载 `/storage/emulated/0/Download/QQ`；点击 TIM 展开滚动到 4 个文件并显示目标高亮；点击 QQ 定位到 Download/QQ 空文件夹并高亮；RW mods 仍正常。 |
| 右侧代码表分类展开 + 双指缩放最长行 + 标签长按（pn21，m4 设计） | ① **右侧代码表侧栏**（`CodeTablePanel.kt`）改为按节分类 + 可展开：`RwCompletion.catalogGroups()` 提供 24 组（21 个 section 分类，合并 `[action_NAME] / [hiddenAction_NAME]` 225 键、`[leg_#] / [arm_#]` 42 键，含空节 `template_NAME/comment_NAME`，+ 通用逻辑表达式 144 / 特殊值 6 / 通用键 2，共 1212 项）；默认全部收起显示箭头+节名+中文+条数，点击展开/收起代码行（code/trans/type/desc）；搜索按分类标题/副标题/hint 或 code/trans/desc/type/scope 过滤，命中组自动展开、计数显示匹配条数，清空恢复全收起；`RwRegression` 增加 24 组/1212 项回归断言。② **双指缩放适配最长代码行**（`CodeEditorView.kt`）：`fitLongestLineFont()` 根据最长行 cell 宽与可视宽度动态计算最小字号（`coerceIn(4sp, 10sp)`）；双指缩小可低于 10sp 直到最长代码行完整显示（下限 4sp），滚动位置钳制到 `maxScrollX()`，10sp 以下注释字号同步缩放；`AppState`/字体弹窗字号范围 4–28sp 并按 0.1sp 取整，菜单字号显示 1 位小数。③ **编辑器标签栏**保持固定在顶栏下方；每个标签支持长按（`combinedClickable` + 触感）弹出 `TabInfoDialog`：语言色点/标题/保存状态/语言名/当前徽标、路径（点击/长按复制）、语言、状态、行数、字符数、文件大小、修改时间（IO 读取，虚拟/受限显示 —），底部 复制路径 / 切换到此 / 关闭标签（未保存弹确认，支持按下标关闭非当前标签）；普通点击仍切换标签、✕ 关闭独立、横向滚动保留 |
| 单位类型待填入分组 + 基础单位模板补全（pn22，m4 设计） | ① **待填入单位类型**（`spawnUnits`/`produceUnits`/`convertTo` 等 `unit name` / `unit name(s)` / `unit ref` 字段）：`RwFieldFill.analyzeLine` 新增 `documentPath`，选项带 `group` 分组；`RwUnitCatalog.kt` 内置 121 个原版单位（`assets/rw_units.tsv`，提取自 RW 1.15 `assets/units`），并按当前编辑文件定位所在模组文件夹（最近含 `mod-info.txt` 的祖先，或 `units`/`mods` 下的单个模组目录），扫描全部 `.ini` 的 `[core] name`（跳过 `dont_load:true`、`.bak`、隐藏文件；根目录 mtime 缓存，保存/填充后失效），生成「原版单位 / 模组单位 / 特殊（IGNORE）」三组；`CodeEditorView` 待填入面板按组绘制紧凑可折叠分组头（▾ 组名 + 数量，默认全展开，点击折叠/展开，与芯片共享滚动），点芯片填入单位名。② **基础单位模板与完整性检查**：`RwUnitTemplate.kt`（`FIX_ID=unit_basic`，`assets/rw_unit_template.txt` 通用模板）对模组文件夹内 `.ini` 检查 `[core] name/price/maxHp/mass/radius`、`[graphics] image`、非建筑（`isBuilding:true` 时豁免）的 `[attack]` 四个布尔值与 `[movement] movementType`，`movementType` 非 `NONE` 时要求 `moveSpeed`；支持 `copyFrom` 逗号多父级递归合并（最多 10 层；`ROOT:`/`CORE:`/`..`/未解析文件跳过），`dont_load:true` 跳过；模组文件夹内非 `.ini` 文本（如 `.txt` 模板）只做普通代码校验，不做完整性检查。缺失项输出到右下角代码检查（`[section] 缺少基础单位代码…`），每条带金色「填充」快捷芯片（m4），一键 `fillMissing()` 补齐缺失键/节（空文件写入完整模板，已有节内插入默认值，非 NONE 移动类型自动补 `moveSpeed: 1`），走撤销栈、可继续编辑。③ JVM 回归新增 `UNIT_TEMPLATE checks=6` 与 `UNIT_FILL checks=5`，官方 134 个代码文件仍 0 问题 |
| 路径引用跳转（ROOT/CORE/SHARED/相对）+ ROOT 下划线/光标间距修正（pn23，m4 设计） | ① **代码路径解析跳转**：新增 `ui/RwPathResolver.kt` 与 `AppState.resolveCodePath()`：按游戏语义解析 `ROOT:`（当前模组根目录：`mod-info.txt` 祖先或 `units`/`mods` 下单模组目录，找不到再回退祖先目录）、`CORE:`（祖先游戏根 `units/`）、`SHARED:`（`units/shared/`）、相对路径（当前文件所在目录）与绝对路径，同时支持 rwmod/zip 虚拟路径（`archive!/entry`），复用 `existsPath` 检测受限存储/压缩包内文件；`RwFieldFill.jumpCandidate()` 提取光标所在/行内 `ROOT:` 链接或 `file`/`file(s)` 字段当前值（多文件取光标所在项）。`EditorScreen` 监听 `onPathJump`：文件用 `state.openFile` 打开（图片/音频进查看器、ini 进编辑器），目录切换文件浏览器并选中；长按 ROOT 路径菜单的「跳转至相应文件」也改用新解析。② **待填入「跳转 →」芯片**（m4，`CodeEditorView.kt`）：待填入面板折叠/展开都在标题与箭头之间显示紧凑金色「跳转 →」按钮（17dp 高、≥44dp 点击区，无跳转时布局与原来完全一致）；仅当路径可解析到真实文件/目录时出现，缺失文件不显示；按（文档路径, 候选路径）缓存解析结果避免逐帧 IO；点击不触发折叠/填充/滚动，拖动超过触摸阈值则取消跳转。③ **ROOT 下划线与光标间距修正**（m4）：下划线由固定 `baseline+3dp` 改为随字号缩放 `baseline + max(1.5px, textSizePx*0.08)`、线宽 `max(1.2px, textSizePx*0.07)`，紧贴路径文字底部；光标上下界改按字体 `ascent/descent`（±1dp，钳制在代码行内）计算，消除路径与下划线/光标之间的空档，长按链接行为不变。④ 回归新增 `PATH_JUMP checks=12`，官方 134 文件仍 0 问题 |
| 全新黑底白 logo 应用图标（pn24，m4 设计） | 与 endpix 当前图标同族的兄弟款：背景 `#060606` 近纯黑 + `#202020` 细蓝图网格（沿用 endpix 的 8×8 legacy / 10dp adaptive 网格几何），logo 纯白 `#FFFFFF` 扁平「`</>` + 底部虚线代码行 + 方块光标」；保留 endpix 同款圆角方形/圆形轮廓与白色粗圆头线条语言。全部 5 档密度 25 个 PNG（legacy/round 48–192、background/foreground/monochrome 108–432）替换；foreground/monochrome 仅纯白+透明，自适应安全区适配无裁剪；`mipmap-anydpi-v26` XML 不变 |
| 内存定义支持 + 选区浮条 + 快捷键入口迁移 + 灰白主题回退（pn25，m4 设计） | ① **单位内存定义**（`RwMemory.kt`）：`@memory 变量名: 类型`（`[core]` 节，支持 `:`/`=`，每行一个变量）与 `defineUnitMemory: 类型 变量名, …` 按游戏 1.15 解析器规则识别；允许类型 boolean/bool、float/number、unit、string/text 及 number[]/float[]/boolean[]/bool[]/unit[]；校验变量名保留字/非法符号/空格、类型错误、缺变量名/类型/冒号、逗号多变量、非 core 节、同文件重复定义类型冲突；待填入对 `@memory` 给出「内存定义 · 内存类型」芯片（12 种类型）并可一键填入，对 `defineUnitMemory`/`updateUnitMemory`/`setUnitMemory` 提供格式提示与模板芯片；行内注解显示「内存定义 name：布尔（boolean）」等；② **选中文字浮条**：选区底部栏只保留「翻译」，剪切/复制/粘贴/全选/取消移到光标/选区上方浮条（避让待填入面板、拖手柄/双指缩放时隐藏、松手恢复，浮条操作直接走编辑器剪贴板/选区 API）；选中时隐藏待填入面板让浮条紧贴选区；③ **快捷键设置入口迁移**：移除文件管理器「设置」里的快捷功能栏区块，在编辑器（ini/代码）右上角 ⋮ 菜单新增「快捷功能栏…」直接打开 `ShortcutSettingsDialog`，空快捷栏提示也直接打开它；④ **灰白主题回退**：UI 调色板恢复 pn11 前 ZCode zai-dark 中性灰白（灰表面/白 alpha 描边/白灰文字/ZCode 蓝强调色/原语法与文件类型色），移除 `BrowserSideDrawer` 等硬编码暖棕金；**仅背景界面（全局星盘 + 文件管理器星盘背景）保持原金色不动** |
| 图片查看器轻量单图层编辑器 + 编辑模式菜单（pn26，m4 设计） | ① **编辑模式**：图片查看器右上角原「endpix 编辑」改为编辑模式入口——检测到 `com.endpix.nativeapp` 时显示「编辑」下拉，展开为「轻量编辑」与「endpix 编辑」两项；未安装 endpix 时不显示菜单/endpix 项，仅显示「轻量编辑」按钮直接进入。② **轻量图片编辑器**（`LightImageEditorScreen.kt`，只编辑单图层；方案沿用 endpix 画布交互但无小地图/图层/时间轴/帧/选区/裁剪/导出）：左侧竖排工具列（移动/画笔/橡皮/油漆桶/取色器），右侧 endpix 默认 32 色调色板 + 60 色/HEX 调色板弹窗，画布双指捏合缩放+平移、移动工具单指平移、双击放大、最近邻锐利像素渲染与透明棋盘格；底栏画笔尺寸 1/2/4/8/16/32 与 −/+ 缩放步进、右上角适应窗口/百分比；撤销/重做（脏矩形像素补丁，上限 20 条且 ≤64MB）、油漆桶扫描线洪泛（超 1200 万像素取消）、取色后回画笔；顶栏返回/文件名/尺寸/未保存状态/撤销/重做/保存（异步编码 PNG 无损、JPG 白底 q95、WebP 无损 API30+，写回原文件/压缩包条目并保留 `.bak`，更新 mediaReload）；未保存返回弹确认，放弃回图片查看器。③ **坑修复**：AndroidView interop 不裁剪子 View，`PixelCanvasView.onDraw` 的 `drawColor(STAGE_COLOR)` 曾铺满整窗盖住顶栏（顶栏可点但不可见）；已在 onDraw 显式 `clipRect(0,0,width,height)` 并对 AndroidView 加 `clipToBounds()`，顶栏恢复显示。 |
| 文件管理器右上角更新绿点（pn27，m4 设计） | 文件浏览器顶栏右上角「更多操作」按钮在 `UpdateHub.hasUpdate == true`（静默/手动检查发现新版本、已下载或下载中断待继续）时，右上角叠加一枚 9dp 扁平绿色圆点（`Palette.Success` 填充 + 1dp `Palette.Panel` 描边，6dp 内缩，带 180/220ms 淡入缩放、140ms 淡出；无更新时不占位）；按钮语义描述同步为「更多操作（有可用更新）」；不弹窗，沿用 UpdateHub 静默更新约定 |
| 从编辑器跳转的图片/媒体返回原编辑页（pn28） | `AppState` 新增 `mediaReturnScreen`（`editor`/`browser`）：`openFile`/`openVirtualFile` 打开媒体前 `captureMediaReturnTarget()` 记录来源——从编辑器（含路径跳转/ROOT 跳转）打开媒体记为 `editor`，从文件夹打开记为 `browser`，从媒体/轻量编辑器内部保持原值；新增 `leaveMedia()`：来源为 `editor` 且仍有标签时回到 `editor`（保持原标签/文档/光标状态），否则回 `browser`；`MediaScreen` 顶栏返回与 `AppRoot` 系统返回键统一调用 `leaveMedia()`；轻量编辑器返回 media 后再返回仍回原编辑器；endpix 桥接返回 media 保持来源不变 |
| 星盘背景重做（pn29，m4 设计） | 文件管理器专属背景 `FileManagerBackground.kt` 与全局共享背景 `AstrolabeTheme.kt` 同步重做：**移除全部文字**（罗马数字、星座英文名、drawText/Paint/Typeface 全部删除，星座只保留连线+星等圆点+四芒星芒）；**圆心靠屏幕左缘、外缘到屏幕右边**——`axis=(0.085w, 0.48h)`、`radius=(0.97-0.085)w=0.885w`（`side=2*radius`；修正首版把直径当半径导致外缘只到屏幕中部的问题），竖屏/横屏/平板同一规则；**所有圆严格同心**并删掉旧偏心黄道环与 equant 偏移圆（“圈歪了”根因），旋转层改为 `offset + requiredSize(2R)` 的方形 Canvas，`graphicsLayer.rotationZ` 绕星盘圆心 axis 旋转而非屏幕中心；12 星座由无界旋转改为 ±6° 有界慢摆（170s/150s，避免左移后可见星座转走）；保留多层同心刻度/2°细刻度带/点环/12 星座/16 芒分面罗盘/星野/偶发流星/暗角，缓存层仅更新 rotationZ(~30fps)、闪烁层 ~15fps，不拦触摸 |
| 文件管理器路径条原地编辑（pn29，m4 设计） | 删除 `BrowserPathDialog.kt` 与跳转弹窗；点击顶栏路径条不再弹窗，而是这条 40dp 路径栏原地变为 `BasicTextField`（等宽 12.5sp、聚焦 Accent 描边、错误 Danger 描边），自动聚焦并弹软键盘、预填当前目录光标在末尾；右侧 X 有内容时清空/已空时再点取消退出，✓ 或 IME Go 调 `AppState.jumpToPath`，成功退出编辑并刷新列表；失败保持编辑态并在顶栏正下方内联显示 20dp 红色错误条（不弹窗不 toast，列表整体下推不遮挡）；系统返回取消还原当前路径；非编辑态长按复制路径保留；顶栏 52dp/☰/更多操作/更新绿点布局不变 |
| INI ROOT 路径下划线贴合字形（pn29） | `CodeEditorView` 新增 `rootLinkInkSpan()`：按 drawEditor 完全相同的 token run 划分与画笔逐段 `measureText(prefix)` + `getTextBounds` 计算墨迹左右边界，不再用 `cellAt * charWidth` 字符格（格子含字形左右 side bearing，长路径下划线两端会多出空白）；下划线起点贴首字形左缘、终点贴末字形右缘，普通代码/注释斜体/任意字号与水平滚动裁剪均适用；垂直位置沿用 pn23 的紧贴基线规则 |
| .bak 复原/保存后缩略图即时刷新（pn29） | `MediaThumbnails` 新增 `invalidate(ctx, path)` 清理该路径内存 LRU 与磁盘缓存（磁盘文件名改为 `hash(path)-hash(keyExtra|isVideo).png` 支持按路径前缀删除）；缩略图缓存键纳入 `refreshToken`（`AppState.mediaReload`），解决同一秒内复原/保存后文件长度与 mtime 相同导致命中旧缓存的问题；`restoreBackup()` 与 `saveEditedImageBytes()` 写回后调用 `invalidate + mediaReload++ + refreshTree()`，图片/视频缩略图与列表大小立即更新 |
| 轻量像素编辑器对齐 endpix（pn29，m4 设计） | 重写 `LightImageEditorScreen.kt`（855 行）并新增 `LightPixelCanvasView.kt`（1874 行画布/撤销引擎/选区/图形/填充）、`LightEditorWidgets.kt`（965 行子菜单/滑条/工具图标/色块/60色调色板）、`LightHsvDialog.kt`（589 行）、`LightResizeDialog.kt`（348 行）。**布局对齐 endpix**：顶栏返回/文件名/尺寸+保存状态/保存；左缘 6 个 42dp 工具按钮顺序 画笔/橡皮/油漆桶/图形/框选/更多工具（画笔橡皮 px 角标、油漆桶移除红点、激活高亮）；右缘 32 色 `EP_SIDE_EXT32` 可滚动调色板（选中白边、半透明显示棋盘底）+ 底部更多颜色；底栏 移动(单指平移开关)/放大/缩小/缩放%徽标/适应窗口/撤销(步数角标)/重做(步数角标)。**子菜单**（点已激活工具开/关，同一时间只开一个，点画布仅关闭不落笔）：画笔（10/60px 档位、当前色、像素 1–60px、透明 0–100%、完美线条、叠色）、橡皮（大小 1–60px）、油漆桶（填充/移除像素）、图形（直线/矩形/椭圆/填充/线宽 1–16px，实时预览，一次撤销）、框选（方框选择/全选/取消选区/复制/剪切/粘贴/删除/裁剪到选区；选区像素对齐虚线框，内部拖动可 lift→移动→落点，粘贴为浮动层可拖动+确认/取消，单次撤销）、更多工具（重回中心/调整大小/翻转横向/翻转纵向/网格/棋盘格/灰度）。**HSV 调色板**：选中色块再点在左侧弹出「取色器 / HSV」；HSV 对话框含 方块(竖 Hue 条+SV 方块)、色环(Hue 环+内 SV 方块)、H/S/V/A 滑条、原色/新色对比、HEX(#RRGGBB/#AARRGGBB) 输入、取消/确认，笔色 ~30fps 实时预览、取消恢复；长按色块打开 60 色+HEX 调色板。**调整大小**：当前 W×H、数字输入+步进、比例锁、3×3 锚点、实时预览、1..8192 与 4000 万像素校验，应用后重建 bitmap、清撤销/选区、适应窗口。**高性能**：单张 ARGB_8888 最近邻、事件历史点合批+Bresenham 插值、64px 瓦片脏矩形补丁池化撤销（每笔一条、20 条/≤min(64MB,堆/8)、重做对称）、迭代扫描线油漆桶（1200 万像素预算）、网格 `drawLines` 复用缓冲且仅像素边长 ≥4px、棋盘格缓存 `BitmapShader` 平铺、onDraw 只画可见区零分配、第二指落下即取消未完成操作且不产生撤销；Compose 仅 tick/selTick/zoom 三个轻状态。修复 Kotlin 属性无 setter 导致网格/棋盘格切换不重绘的问题（AndroidView update 末尾显式 `v.invalidate()`） |
| 图片查看器背景三档切换（pn29，m4 设计） | 仅图片查看器：右上角（缩放徽标旁）新增「背景 · 灰/白/棋盘格」按钮，点击展开三选一芯片（灰 `#3A3A3A` / 白 `#FFFFFF` / 浅灰白棋盘格），`rememberSaveable` 保存；`ZoomImageView` 背景改为自绘支持三档，透明 PNG 透出棋盘格/白底/灰底，图片仍最近邻防模糊；不影响音频/视频页与缩放操作 |
| UI 白灰配色 + 全 UI 柔和阴影（pn30） | ① **蓝色 UI 配色改白灰**：`Palette.Accent` 由 ZCode 蓝 `#4099FF` 改为近白灰 `#E6E6E6`，`AccentSoft` 改白灰 16% 透明 `0x29E6E6E6`；`FileTypes.kt` 中蓝色系文件类型/语言色（原 `#4099FF`/`#80BEFF`）改白灰 `#E6E6E6`/`#C8C8C8`；文件夹图标、顶栏/底栏按钮、标签、选区、HSV、媒体按钮等全部 chrome 统一白灰；代码语法高亮 `TokenColors` 保留。② **全 UI 套用 endpix 同款柔和外部阴影**（`SoftShadow.kt`：4.5dp 外扩 + 2.16dp 下移、12 层、normal 0.58 / strong 0.70）：核心组件 `FlatIconButton`(6dp)、`FlatChip`(5dp)、`TypeBadge`/`IconBadge`(4dp)、`FlatTextButton`(6dp)、`FlatPillButton`(6dp)、`FlatRoundButton`(6dp)、`ShortcutKey`(5dp)、`SelectionAction`(5dp)、活动标签(5dp)、Toast/对话框/菜单/侧栏(已有 14–16dp strong)；文件管理器路径条(4dp)+内联错误框、权限横幅(6dp)、树行文件夹/缩略图徽标(4dp)、底栏 5 个动作按钮(5dp)、更新绿点/标签小徽标；编辑器顶栏/标签/查找/状态/快捷栏/字号步进/代码检查说明条(8dp)；媒体查看器编辑模式菜单、错误卡、提示胶囊、背景切换按钮与选项、缩放徽标、音频/视频圆钮/胶囊/信息格；轻量像素编辑器左工具栏 6 钮、右色块、底部缩放/撤销重做、子菜单(14dp strong)、方形按钮/10-60px 档位/60色格/HSV 模式芯片/对话框(14dp strong)/调整大小锚点/颜色菜单；设置/书签抽屉/详细选项/属性/翻译/音效转换/标签信息等对话框按钮与磁贴。阴影统一写在 `clip` 之前并按需留 `SoftShadowRoom`，按钮/色块带底但仍无内阴影，面板内部不重复投影 |
| 应用图标重设计（pn30） | 全套 5 档密度 × 5 文件共 25 个 PNG 重新生成：背景保持近纯黑 `#060606`，蓝色直线网格改为**45° 斜网格**（参考 endpix 图标网格的可见度/间距/线宽：自适应 432px 层约 40px 垂直间距、4.2px 线宽、浅灰 `#646464`；legacy 192px 约 27px 间距/2.5px 线宽）；主体保留白色圆头 `</>`；**删除底部横向虚线与竖向方块光标**，替换为 endpix 图标同款**白色圆角五角星**（取自 endpix 星形轮廓，位于 `>` 下方，55px@432 归一化坐标）；`</>` 与星星加**白灰渐变柔和投影**（偏移 +10/+12、高斯模糊 5.8、白 `#F4F4F4`→灰 `#6E6E6E` 竖直渐变、alpha 0.72）；background=黑底+45°网格、foreground=透明底 logo+星+阴影（安全区内）、monochrome=纯白 logo+星无阴影、legacy 圆角方形/round 圆形合成；PIL 高倍超采样 + LANCZOS 抗锯齿；任务栏实测图标清晰可辨，与 endpix 图标同族且区分明显 |
| 代码检查说明条（pn30） | 点击右下角「代码检查」面板任一报错条目时，除原有跳转到对应行/列外，在**标签栏正下方**显示一条非模态说明条（覆盖在代码区顶部，不拦截触摸/不抢焦点/不改变编辑器布局，键盘与编辑操作照常；7 秒自动消失，点击其他条目替换并重新计时，切标签或错误清空时立即消失）。新增 `ui/RwIssueExplain.kt`：`data class RwIssueExplain(category, detail)` + `explainRwIssue(issue)` 按报错类型给出简短说明（基础单位模板 / 内存定义 @memory / 宏定义 @define / 节 Section / 缺少所属节 / 未知代码名 / 缺少冒号·代码名·值 / 值类型错误 / 宏引用 / 三引号未闭合 / 引号未配对 / 赋值比较 / 逻辑条件 / 括号配对 / 语义限制 / 重复代码名 / 兜底）；说明条为带阴影圆角 PanelHi + 橙色圆点，`category：detail` 文本 **`maxLines = 3` + Ellipsis** 硬限制最多 3 行 |
| MT 语法高亮修正（pn31） | 按主人提供的 MT 管理器 `.Rw_Shell.mtsx` 原样重写 Rust `rw_shell` 词法（此前为近似实现）：严格按 `.mtsx` `contains` 顺序与捕获组/区域语义实现——① 行尾 `#RRGGBB`/`#AARRGGBB` 变为 `parseColor(2,auto,HEX,default)` 色块（按亮度选黑/白底、按 AARRGGBB 与底色混合、色块覆盖错误红字，如 `#FFAA00` 黑底黄字、`#80FF0000` 白底粉字）；② `#!.*` 为 errors（红粗斜体+下划线）；③ `#` 注释（灰斜体）；④ 行首 `[ ... ]`（贪婪到行末最后一个 `]`，wai=默认色粗斜体，尾部其余内容继续按规则高亮）；⑤ `exp`：`$var`/`$1`（variable）、`${}`（`$` keyword、`{`/内容/`}` variable、内嵌 exp/str/num）、`$()`（`$` keyword、`(`+函数名 funName、内容默认+内嵌 exp/str/num+`;{|` 后 funName、`)` funName）、反引号调用（开/闭反引号+函数名 funName、内容默认+内嵌规则）；⑥ `str`：`\.`、`"""` 跨行状态（`$` 表达式仍高亮、括号区继承字符串色、未闭合 `(` 红色 error）、单引号（无转义/无表达式，未闭合跨行到 EOF 状态）、双引号（`\.`+exp，行尾结束）；⑦ `num` 精确边界规则；⑧ 关键字 if/then/else/elif/fi/for/while/in/do/done/case/esac；⑨ 行首 `function name(`（keyword+funDefName）与 `name(`（funDefName），`name` 行首或 `;{|` 后 funName（`\b` 且非 `=`/`+=` 赋值，上一行以 `\` 结尾时抑制行首 funName）；⑩ `shell` 括号区域必须配对的 `mustMatchEnd`（配对后括号及参数为默认色；未配对的 `name(` 落入 error 红色，线与行内调用参数默认不染色，行首函数定义后的参数继续按顶层规则高亮）。颜色采用 `.mtsx` 暗色列与 MT 暗主题实测色：default `#A9B7C6`、keyword/funName `#C17C41`、funDefName `#F6C87B`、variable `#8195B7`、number `#6897BB`、string `#6A8759`、comment `#808080`、error/errors `#FF4040`、wai 默认色粗斜体、errors 红粗斜体+下划线。实现：Rust `TokenKind::ColorLiteral=14`、`LexState::{RwSingleString,RwContinued}`、`rw_shell` 词法整体重写；Kotlin `Palette.RwText/RwTokenColors`、`CodeEditorView.rwShellMode/rwTokenPaints/drawRwColorLiteral`（`EditorScreen` 按 `languageId=="rw_shell"` 切换）；语言扩展名补 `rw_shell`（`.Rw_Shell` 文件）。回归 `rw_shell_matches_default_mtsx_rules` 重写覆盖全部规则；`cargo test -p endmce-core` 31 全过 |
| RW 源码语义校验 + 当前 INI 索引待填入（pn32） | 依据还原的 RW 1.15 源码提取 `assets/rw_field_specs.tsv`（1329 行：scope/key/kind/arg/default），`RwValidator` 按节精确校验：严格 bool 仅 `true/false/1/0`（LogicBoolean 字段才接受 if/and/or/not）、静态 float 无 s/ms 后缀、time/rate 仅小写 `s`（不接受 ms）、Android 颜色仅 `#RRGGBB`/`#AARRGGBB` 或颜色名、精确枚举常量、rect 四整数、logic_number/logic_unit 表达式；内存定义 canonical 类型冲突（boolean/bool 等价）、`updateUnitMemory`/`setUnitMemory` 赋值语法与变量存在/数组下标/类型检查、`sendMessageWithData` 通用键值写入、`shrinkArrays` 仅 number[]/unit[]、逻辑 `memory.变量` 未定义检查、`@copyFromSection` 当前文件节存在/非空/自引用/循环/10 层限制、turret copyFrom/projectile/leg-arm copyFrom 引用目标、altProjectile+Condition 与 decal basePosition 互斥、跨键约束（total_frames、cooldown、streamingCost/switchPrice/resourceRate、canNotBeDirectlyAttacked、修复 tags、maxTransportingUnits、teamColoringMode、ai_upgradePriority、forceUnloadTransportNow_onlyOnSlot、autoTriggerOnEventRecursionLimit）、hiddenAction_/canBuild_ 重复键始终报错；`RwDocIndex` 索引当前文档节/键/内存变量/单位名，`RwFieldFill` 待填入按节显示精确类型选项并索引当前文件 `@copyFromSection` 节、`setUnitMemory`/`updateUnitMemory` 变量、`shrinkArrays` 数组变量、logic `memory.*` 变量、turret/projectile/effect/action/animation/resource 引用及当前单位名；`RwIssueExplain` 增加内存赋值/复制节/引用目标等分类说明 |
| UI 全局动效补全（pn33） | 侧栏/抽屉原有滑入保留；补齐其余面板与弹窗动画：`FlatDialog` 关闭（返回/点外部）scale/fade/rise 退场；`LightHsvDialog` 遮罩淡入 + 面板 0.90→1 缩放/上浮 + 退出淡出；轻量图片编辑器子菜单（画笔/橡皮/油漆桶/图形/框选/更多工具）、颜色菜单、浮动像素确认条 `AnimatedVisibility` 淡入+方向滑入+缩放（含退场）；图片查看器「编辑」Popup 右上锚点缩放/淡入/位移入场与退场；编辑器 `issueExplain` 说明条淡入+顶部滑入（保持非模态不拦截触摸）；全局 toast 淡入+上移+缩放；文件管理权限横幅展开/淡入；`CodeEditorView` 补全弹窗 140ms 淡入缩放、待填入面板出现/展开/折叠 130–150ms 淡入缩放（ValueAnimator，离窗取消，命中矩形保持最终位置）；代码表分类展开与编辑器文件树重排用 `animateItem` 平滑过渡 + 抽屉树箭头旋转动画 |
| 轻量编辑调色板对称 + INI 颜色代码下划线/HSV 调色（pn34） | ① 轻量图片编辑器右侧调色板改为与左侧 6 个 42dp 工具按钮对称：可见 6 格 42×42 色块（总高 272dp = 6×42+5×4），32 色可滚动查看，末尾保留「更多颜色」按钮；② RW Shell INI 颜色字面量（`#RRGGBB`/`#AARRGGBB`）渲染改为实际颜色文字 + 同色下划线；与深色编辑背景对比度 <5 的颜色（中灰、深灰、黑等）在十六进制代码后绘制白灰 `#E6E6E6` 背景片并按 alpha 合成文字；③ 点击颜色代码打开 HSV 调色板（复用 LightHsvDialog）：拖动实时在代码中用新颜色/新十六进制文本预览（不改文档不产生撤销），确认后一次替换颜色代码（保留 6/8 位格式），取消还原；新增 `RwColorCode.kt` 负责解析/格式化/对比度/合成 |
| 背景同心修正 + 单位预览悬浮窗（pn35） | ① 修复文件管理器/通用星盘背景「十字中心圆形」偏位：此前旋转圆盘层用超大 `requiredSize` 子画布，Compose 会把超出父约束的子项水平居中，导致圆盘中心比指南针轴心左偏约 416px（1080 宽屏）；现改为全屏 Canvas + `withTransform { rotate(angle, pivot = axis) }`，所有圆环/星座/罗盘共用同一轴心，轴心移到屏幕左侧 `(0.085w, 0.5h)`、外缘 `0.97w`，垂直居中；② INI 文本模式右上角新增可折叠「单位预览」悬浮窗（`RwUnitPreview.kt`）：解析 `[graphics] image/image_back/image_turret/image_shadow`、`total_frames/frame_width/frame_height/default_frame`、`imageScale/scaleImagesTo/turretImageScale/scaleTurretImagesTo`、`image_offset/shadowOffset`、运动帧 `animation_moving_start/end/speed`（或 `[animation_moving]`）、`[turret_*]` 与 `[leg_*/arm_*]`（含 copyFrom）；按当前 INI 路径解析本地/ROOT/CORE/SHARED/压缩包图像并缓存解码；棋盘格背景上合成影子（AUTO 轮廓或显式 shadow 图，含偏移）、背图、腿/臂、主图当前帧、炮塔图像，自动循环运动帧并显示帧号/组成摘要；缺少 image 时显示提示；可点标题折叠为小胶囊，说明条出现时自动下移 |
| 软件声明/致谢/应用图标（pn36） | ① 文件夹模式右上角菜单新增「软件声明」：品牌标识（世纪工艺 logo 图标 + Century Craftsmanship / 世纪工艺）置顶，含版本、自动检查更新、GitHub Releases 在线更新、引擎、项目链接、致谢名单（仅列制作者 ANE^3(析夜雨)）、权限说明、免责声明；致谢名单弹窗顶部同样显示世纪工艺 logo，只列制作者。② 设置新增「应用图标」：默认图标 / 世纪工艺两种预设通过 activity-alias 真实切换桌面图标（`AppIconManager`，禁用旧 alias 时不带 DONT_KILL_APP 让 OEM 桌面刷新图标，切换后应用返回桌面；启动 `ensureApplied` 修复升级后状态），自定义图像选择后裁成方形 PNG 保存（files/custom_app_icon.png），通过 ShortcutManager 请求固定/更新桌面快捷方式（ShortcutInfo 必须 setActivity(MainActivity) 才会弹出系统确认），另提供「更新桌面图标」「清除自定义」与 Android 限制说明。 |
| 应用图标对齐 endpix（pn37） | 默认应用图标资源（5 档 mipmap 的 ic_launcher / round / background / foreground / monochrome 共 25 个 PNG）换成与 endpix 相同的蓝底网格 + 白色画笔/三横线/五角星图标，去掉原黑底 `</>` 中星星左侧的两根线；世纪工艺（LauncherCentury）图标与图标切换设置保持不变 |
| CORE/SHARED 图像跳转与游戏安装包样品（pn38） | ① 新增 `core/GameApkSample.kt`：Rusted Warfare APK 备份样品（校验含 `AndroidManifest.xml` + `assets/units/`，复制到私有 `files/game_sources/`，最多保留 2 份，SHA-256 前缀命名），设置新增「游戏安装包样品」区（选择 APK / 更换 APK / 清除样品、状态与大小）；文件管理器打开 `.apk` 时若是 RW 包自动备份样品。② 路径跳转门禁：`CORE:` / `SHARED:` 只在存在安装包样品时解析到 `样品.apk!/assets/units/…` / `…/assets/units/shared/…`；无样品时 `AppState.resolveCodePathInfo` 返回 blocked，编辑器长按链接菜单显示禁用项与备份提示，不提供跳转；有样品时注入同一门禁，单位预览的 CORE/SHARED 图像也随样品可用。③ 编辑器内联链接下划线/长按菜单与待填入跳转 token 扩展为 `ROOT:` / `CORE:` / `SHARED:`。④ 原版（样品 APK 内）图像只读：`mediaReadOnly` 打开后图像查看器右上角只显示「只读」徽标，隐藏/拦截轻量编辑与 endpix 编辑（提示「CORE 图像不支持编辑」）；`ArchiveFs` 对 `.apk` 容器拒绝写/改/删/改名。 |
| 节标题加粗放大 + 跳转窗口文件预览（pn39） | ① 代码模式 RW Shell 的节头行（`[core]`、`[graphics]`…）改用专用 `rwSectionPaint`：字号 1.28×、fake-bold 斜体，并用 `textScaleX = charWidth / 大字号M宽` 保持等宽单元格对齐（光标/选区/命中不变）。② 长按 `ROOT:`/`CORE:`/`SHARED:` 的跳转窗口改为 `PathJumpDialog`：先显示目标简要预览再跳转——图像棋盘格缩略图（像素锐利 `FilterQuality.None` + 尺寸角标）、音效卡片（大播放/暂停按钮 + 进度条 + 时间 + 格式/采样率/声道/码率/大小摘要，可试听）、视频首帧 + 时长、文本前 10 行片段、其他类型文件信息；保留复制路径/取消/跳转按钮，无样品/未找到/加载中均有对应提示；临时预览文件用后清理。 |
| RW 校验器源码语义修正（pn40） | 按 RW 1.15 源码与真实模组校准报错类型：① 语言切换键 `<key>_<locale>`（如 showMessageToAllPlayers_zh / displayName_zh / isLockedAltMessage_zh，任意语言后缀）在 base key 为 string 时按同类型校验；② `setResourcesWithLogic` / `addResourcesWithLogic` / `addResources` 按 DynamicResourcePrice.parse 解析（深度感知 `,|` 分割、`资源=逻辑表达式` 右值按 LogicNumber、支持中文资源名/flag 范围/纯数值 credits），`price` / `takeResources` 支持任意 Unicode 资源名与内置类型；③ 逻辑表达式不再限制 ASCII（支持 `self.resource.屋顶透明-0.1`、`memory.背包容量`、`select(...'中文'...)` 等），仅裸词仍报错；④ 跨文件模板：`RwExternalContext` 递归合并 `[core] copyFrom:` 文件并自动合并 `all-units.template`（当前文件优先），未知内存/`@copyFromSection` 目标按合并后文档判断；无 [core] name 或 name 为 `${宏}` 的模板/片段文件与 `template_*` 节放宽上下文相关检查，`@memory` 允许写在 template_ 节；⑤ template_ 节内 `mutatorX_*` 等键按任意 scope 匹配、未知 scope 类型跳过；⑥ `[comment]` 节与 comment_* 同样忽略；无冒号装饰分隔线（游戏仅警告）与 `@global` 自由文本（含撇号）不再报错；`@define` 允许空值（源码允许）；`memory.变量` 引用支持 Unicode 变量名。实测：z3 模组 164 文件 0 误报、LoS 与 G1 模组 26 文件 0 误报、官方 134 文件 0 误报；RW32 checks=143 ok。 |
| APK 安装包查看 + DEX 查看器（pn41） | ① `.apk` 按 MT 管理器方式作为只读压缩包在文件树展开（APK 图标、meta 显示「安装包（只读）」，可浏览 assets/res/lib/META-INF 等；`ArchiveFs` 对 `.apk` 拒绝写入/修改/删除/改名）；文件管理器点开 RW APK 时后台自动备份为游戏安装包样品；设置 →「游戏安装包样品」新增「查看 APK」，文件树新增「游戏安装包样品」根节点；② 新增只读 DEX 查看器 `DexViewer.kt` + `core/DexParser.kt`：解析 DEX 035–040 头/字符串池/type/proto/field/method/class_def/class_data/code 元数据，APK 内 `classes.dex` 等或独立 `.dex` 均可打开（`AppRoot` 路由 `dex`，返回浏览器/编辑器）；概览统计（类/方法/字段/字符串）、4 个标签页（类列表按包折叠、方法、字段、字符串池点击复制）、搜索过滤、类详情（访问标志、extends/implements、源文件、字段与方法的类型/签名/寄存器/指令数）。真机验证 RW 1.15 APK 展开显示 6 项，`classes.dex` 解析出 1641 类/11736 方法/9580 字段/12829 字符串，包展开、类详情、方法标签页、字符串标签页正常；「查看 APK」进入样品根节点正常。 |
| 单位预览源码级重做 + 工程模式 + 动画编辑器 + 文本模式开关（pn42） | ① 单位预览按 RW 1.15 源码（CustomUnitLoader / CustomUnit / MapRenderUtils / LegModule / LegArmConfig / AnimationConfig / DirectionFrameConfig）重写渲染（`RwUnitPreview.kt` 解析 + `RwUnitRender.kt` 渲染/模拟）：所有位图关闭滤波/抗锯齿（像素锐利、不随资源密度缩放）；阴影按源码生成 AUTO（仅第 0 帧剪影）/ AUTO_ANIMATED / FILE（`image_shadow_frames` 逐帧），位置取 shadowOffsetX/Y（不随 z 抬起）并跟随 `getDrawingAngle(true)`、应用 imageScale（含 animationScale）；绘制顺序按源码：占地格 → 背图（drawExtra：中心在单位原点、y 减 z、不旋转、image_back_always_use_full_image 整图/否则首帧尺寸）→ drawUnderAllUnits 腿 → 普通腿（脚底阴影/脚/腿）→ 阴影 → 本体（image_offsetX/Y/H、y 减 z、rotation+90、imageScale=scaleImagesTo*globalScale/frameWidth*imageScale）→ 炮塔（computeTurretPosition：attachedTo 递归、offsetX/Y 旋转与 yAxisScaling、height、z 叠加；rotation= turretAngle+90、turretImageScale、image_drawOffsetX/Y 减偏移）→ drawOverBody 腿；腿用源码初始公式 `targetX=cos*positionY-sin*positionX / targetY=cos*positionX+sin*positionY`、attach_x/y 随 body 旋转、脚图 full 旋转、腿图按 attach-foot 距离裁切拉伸并旋转、footShadow 地面位置/旋转、drawDirOffset/spinRate/drawFootOnTop/alpha；炮塔/腿 copyFrom 继承、turret invisible、`SHARED:`/`CORE:` 走游戏安装包样品、`SHADOW:` 自动剪影转换；建筑占地：解析 footprint / displayFootprint / constructionFootprint / buildingToFootprintOffsetX/Y，按 tile=20 在底部绘制占用格（displayFootprint 优先、constructionFootprint 差异用橙色虚线），面板与工程模式均显示。② 工程模式：预览面板头新增「工程」按钮（激活态显示），全屏 Dialog（`RwUnitEngineering.kt`）：中心线/原点十字、构成列表（本体/影子/背图/炮塔/开火点/腿/臂）、绑定线（原点→炮塔安装点→枪口、父炮塔→子炮塔、腿 attach→foot）、画布点选/拖动或列表选中后拖动任意部件（选中部件优先于重叠图元；Δ 仅预览，不影响 INI），±X/±Y 1px 微调、重置选中/全部重置；开火点按源码 barrelX/barrelY/barrelHeight 与 turret angle/isFixedFiring 计算并支持拖动（自动换算为 barrel 局部坐标）；「播放」页：移动（move 动画 + 按 LegModule 逻辑的腿部步态模拟/抬腿落地/neighbour 限制）、炮塔闲置（idleSpin/idleSweep/idleDir/attachedTo 跟随）、悬浮（z 接近 targetHeight + targetHeightDrift 正弦漂浮，阴影留在地面）、阴影/占地/中心线/绑定/开火点开关、朝向 0..360° 滑条与 0°/90° 快捷键。③ 动画编辑器：解析内置 `[graphics] animation_moving/idle/attack_*` 与所有 `[animation_*]` 节（legacy 关键帧 `leg1_0.5s: {dir:90}`、body frame/scale、leg x/y/dir/height/alpha、effect 事件、pingPong、blend、direction_* 朝向上/下方向帧）；工程模式激活时文本中动画节行及 `[graphics]` 的 `animation_*` 行显示青色下划线，长按直接进入该动画的工程模式（默认落在「动画」页），支持播放/暂停、0.5×/1×/2×、时间轴拖动逐帧检查、轨道关键帧列表；播放动画期间仍可切到构成拖动部件核对偏移。④ 预览面板支持单指拖动、双指捏合缩放、双击复位（`PreviewViewState` + 自研手势，等比缩放 0.1×~80×；工程画布同样支持）。⑤ 文本模式开关：「补全 / 待输入 / 报错提示」三项加入右上角 ⋮ 菜单（直接显示 开/关，不再埋在「更多…」），并新增快捷栏动作 `rw_completion` / `rw_assist` / `rw_diagnostics`（默认快捷栏前三个按钮，已有自定义快捷栏一次性迁移补齐；按钮按开/关高亮/变暗）；`AppState.rwAssistEnabled/rwDiagnosticsEnabled` 持久化：关闭补全即隐藏补全弹窗，关闭待输入即隐藏「待填入」悬浮面板，关闭报错提示即隐藏红字/下划线与右下角代码检查面板（同步清掉错误说明条）。真机验证（vivo 10AD8R0Q7C000EM）：experimental_spider 6 腿/炮塔/绑定/脚影正常，工程模式拖动本体 Δ(16.9,0) 与开火点 mainCannon barrelY 16→24.01、leg 动画 dance 300t 轨道播放、动画节下划线+长按直达动画页；bug_generator 2×2 占地格与 43×38 图像居中吻合；experimental_gunship 从样品 APK 读取 SHARED 炮塔 6、悬浮 z=5.2 阴影留地；experimental_tank 10 炮塔(attachedTo/copyFrom) + 移动帧 1/3→2/3；missile_tank idleSpin 1.5 炮塔持续旋转、invisible 炮塔隐藏；bad.ini 3 条报错红字+面板可被快捷栏关闭/恢复；补全/待输入/报错三项菜单与快捷栏开关实测；双指捏合（uiautomator 注入）放大清晰像素、双击复原在面板与工程画布均生效。测试：RW 回归 fixtures 77 failed=0、RW32 checks=143 ok；release 4,270,206 B sha256 e4a092cae56c1f78b7a27c49fbe98cdca0e451ff55d5d39a95a399e254597875。 |
| UI 阴影轮廓修正 + 圆弧形状（pn43） | ① `SoftShadow.kt`：阴影层裁剪到元素真实轮廓之外（Compose `clipPath(ClipOp.Difference)` / Canvas `clipOutPath`），不再把整块黑色填充画在半透明元素背后——修复半透明按钮/徽章/圆弧卡片内部发黑、渐变错误；② `softBottomShadow` 新增 `Outline.Generic` 支持：任意路径（圆弧/自定义形状）沿真实轮廓用圆角描边逐层外扩（Minkowski 圆角扩张），不再跳过或使用矩形近似；③ 补齐圆弧/曲线 UI 阴影：`VinylDisc` 唱片（CircleShape 柔和投影）、跳转预览音频/视频圆形播放键（CircleShape 投影）、编辑器输入法组合态小胶囊（Canvas 柔和投影）、选区手柄钢笔尖（曲线路径逐层柔和阴影取代两层硬拷贝）；④ 所有 `softBottomShadow` 圆角/胶囊/圆形（ShapeSmall/Medium/Large、CircleShape、开关胶囊、圆形按钮、色块）阴影仅绘制在形状外部，元素内部保持纯色。真机验证：音频页播放圆钮/5s 圆钮/黑胶唱片阴影为圆形且内部无发黑、旋转弧线清晰；编辑器选区钢笔手柄沿曲线柔和阴影无重影；快捷栏、对话框、芯片圆角阴影干净；测试：REGRESSION cases=77 failed=0；release 4,270,206 B sha256 c2ed56db733c47af6d216ccbea1c9284adc637fb7932f31e48002f0a9e6ff71f。 |
| 内置高性能浏览器（pn44） | 全新内置 Chromium/WebView 浏览器（`ui/BrowserHub.kt` 内核 + `ui/BrowserScreen.kt` 扁平 UI）：① 高性能引擎：每标签独立 WebView、上限 5 个；主页标签不创建 WebView（按需懒创建）、后台标签 `onPause` + `RENDERER_PRIORITY_BOUND`、当前标签 `onResume` + `IMPORTANT`、切回 `onResume` 恢复渲染；`LOAD_DEFAULT` 缓存 / DOM Storage / `offscreenPreRaster` / 内置缩放 / 安全浏览 / API 33+ 算法暗色 / 干净 Chrome UA（手机版 + 电脑版 UA 与 `width=980` 桌面视口脚本）/ Cookie + 第三方 Cookie / `target=_blank` 改写同窗口 / SSL 错误阻止 / 主框架错误页 / 渲染进程崩溃自愈 / `pauseTimers`/`resumeTimers` 与前后台生命周期 / 标签·桌面模式·搜索引擎持久化与冷启动恢复；② 扁平界面：52dp 顶栏（后退、前进、地址栏、标签计数徽章、菜单）+ 2dp 加载进度条；地址栏聚焦全选、清空/刷新/停止、安全盾/搜索/地球图标、电脑版「桌面」徽章，智能识别网址或搜索词（Bing / Google / DuckDuckGo）；原生主页（品牌头、搜索卡+引擎切换芯片、8 个快捷访问磁贴、提示卡）；错误页（重试 / 主页 / 系统浏览器）；标签面板（n/5 计数、新建（达 5 禁用）、切换、关闭、上限提示）；菜单面板（主页 / 刷新或停止 / 新建标签 / 在系统浏览器打开 / 搜索引擎切换 / 电脑版网站开关 / 清除浏览数据确认框 / 关闭浏览器）；面板实底纯色 `#262626` + 细边 + 16dp 强柔和阴影，遮罩点击/返回键优先收起面板；③ 下载与文件选择：`DownloadListener` 走系统 DownloadManager（透传 Cookie/UA，保存到公共 Download 目录，失败回退应用外部目录，toast 提示）；`<input type=file>` 经 `ACTION_OPEN_DOCUMENT` + 固定请求码 `MainActivity.onActivityResult` 直接回传 `BrowserHub`，Activity 被系统重建也不丢回调；`usesCleartextTraffic=true` 支持 http 站点；④ 入口与恢复：文件浏览器右上角 ⋮ 菜单「内置浏览器」（`IconKind.Globe`）与左侧抽屉新增「工具」区「内置浏览器」；`AppState` 会话恢复记录 `screen="web"`，Activity 重建/冷启动时自动回到浏览器并由 WebView 恢复标签页（适配“不保留活动”/文件选择器/系统浏览器返回场景）；关闭浏览器（菜单红字）或主页按返回键回到文件浏览器。真机验证（vivo 10AD8R0Q7C000EM，versionCode 44 / pn44）：抽屉与文件菜单入口、原生主页、Bing 搜索与地址栏网址导航（Google/DuckDuckGo 引擎切换选中）、加载进度与 URL 同步、前进/后退及系统返回键网页后退、4 标签切换/新建/关闭/上限 5 禁用与提示、菜单各项（电脑版布局+桌面徽章、搜索引擎切换、清除数据确认+toast、系统浏览器打开 Chrome、关闭浏览器）、错误页（ERR_NAME_NOT_RESOLVED 重试/主页/系统浏览器）、本地 HTTP 测试页加载、test.zip 下载落盘与 toast、`input type=file` 选择 test.zip 页面回显（Activity 重建后仍生效）、会话恢复与冷启动直达浏览器；测试：REGRESSION cases=77 failed=0；release 4,342,710 B sha256 6a0784494ddf96ebbeb13cd18dee9b3e377144bc487d58e4fa337f5aa1b733a3。 |
| 自定义编辑器 / 界面背景（pn45） | 右上角设置新增「编辑器背景」区（文件浏览器 ⋮→设置；编辑器右上角菜单也新增「背景设置…」入口，同一面板；`ui/BackgroundStore.kt` + `ui/BackgroundSettings.kt`）：① 静态图片：选择图片文件（系统文档选择器 image/*）复制到应用私有 `files/custom_bg/`，`ImageDecoder`（API 28+，兼容 EXIF、软件解码、最长边限 2048px）解码；三种显示方式「填充裁剪 / 完整适应（整张不裁剪）/ 拉伸铺满」；编辑器遮罩滑条 0–90%（默认 45%）；② 动态 HTML：选择单文件 `.html`（≤16MB，校验扩展名或以 `<` 开头），复制后由后台透明 WebView 渲染（JS / DOM Storage / 本地文件访问 / 媒体自动播放；拦截触摸与焦点、非当前页跳转、alert/confirm/prompt 静默处理；应用进后台 `onPause`、回来 `onResume`）；⚠ 关键实现点：后台 WebView 必须包在 `FrameLayout` + `MATCH_PARENT` LayoutParams 中（Compose `AndroidView` 直接托管时 Chromium 初始包含块高度按 0 计算，`html/body{height:100%}` 与 `vh/vmax` 全失效，背景只剩绝对定位元素可见），并等首次布局完成后 `postDelayed` 再 `loadUrl`；③ 全界面应用：`AppBackgroundLayer` 替换 AppRoot 默认星盘背景（编辑器 / 媒体 / DEX 查看器）与文件管理器专属星盘；编辑器 `CodeEditorView.setEditorBackground` 在自定义背景时改画半透明遮罩（`0x0A0D12` + 遮罩百分比）替代 80% 不透明底色；媒体查看器沿用 55% Backdrop、文件管理沿用 20% 暗化遮罩，预览与实际一致；浏览器与轻量图片编辑保持不透明；④ 背景设置预览：设置内 156dp 卡片实时显示背景，支持「编辑器 / 文件管理 / 媒体」三种界面 mock 叠加（编辑器按当前遮罩、文件管理 20%、媒体 55%；HTML 为实时 WebView 动态预览）；「全屏预览」全屏 Dialog 按真实比例模拟三种界面、整屏不裁剪显示（嵌套全屏 Dialog 通过 `DialogWindowProvider` 显式 `MATCH_PARENT` + `fitInsetsTypes=0` + `layoutInDisplayCutoutMode=ALWAYS` + `setDecorFitsSystemWindows(false)` 铺满整屏，底部悬浮「全屏预览 / 编辑器 / 文件管理 / 媒体 / 关闭」控制条，mock 底部留 64dp 避让）；⑤ 恢复默认：区头红字「恢复默认」（有自定义时启用）删除 `custom_bg` 文件、清空 `endmce_bg_prefs` 并重置模式/显示方式/遮罩，编辑器与文件管理立即回默认星盘背景并 toast「已恢复默认背景」；设置持久化，Activity 重建/冷启动保持；⑥ 选择器健壮性：图片/HTML 选择走 `Activity.startActivityForResult` 固定请求码（0x4B01 / 0x4B02），`MainActivity.onActivityResult` 直接交给 `BackgroundStore.importAsync`（IO 线程复制/校验/解码 → 主线程应用状态 + toast；重建 Activity 时用 `pendingBgToast` 在 onResume 补发），本机“不保留活动”开启时从编辑器选图/选 HTML 后自动恢复原界面并生效。真机验证（vivo 10AD8R0Q7C000EM，versionCode 45 / pn45）：默认设置页与编辑器「背景设置…」面板、静态图片（1600×1000 测试图）填充裁剪与完整适应（整图不裁剪）、编辑器遮罩滑条 45%→85%、HTML 动态背景（时钟毫秒+移动光球+旋转圆环，连续截图确认逐帧变化）在文件管理/编辑器/设置卡片/全屏预览实时渲染、全屏预览三种界面切换与关闭、编辑器与文件管理应用和恢复默认、Activity 重建返回原界面、深色编辑器文字可读；测试：REGRESSION cases=77 failed=0；release 4,359,218 B sha256 6a87812323c17612f3f254c9133ebf713c33cf82612f3943be8b6b7dffd3856d。 |
| 应用图标修正（pn46） | 修正 pn37 误换 endpix 图标：恢复 pn30 之前的黑底 `#060606` + 45° 灰色斜网格（legacy/adaptive 两套网格几何）+ 白色圆头 `</>` + 白灰渐变柔和阴影 + 圆角五角星；并在星星左侧加回两条白色圆头横线（长线 + 短线，沿用 pn24 底部两条虚线的节奏，与星星中心对齐、位于 `</>` 下方）；按 pn30 生成脚本改进重生成 5 档密度（mdpi..xxxhdpi）共 25 个 PNG（ic_launcher / ic_launcher_round / ic_launcher_background / ic_launcher_foreground / ic_launcher_monochrome）；世纪工艺图标与图标切换设置不变。真机验证（vivo 10AD8R0Q7C000EM，versionCode 46 / pn46）：force-stop 桌面后应用抽屉中 endmce 图标为黑底斜网格 `</>` + 白色五角星 + 星左侧两条白线，点击 LauncherDefault 正常启动应用（文件页默认星盘背景）；测试：REGRESSION cases=77 failed=0；release 4,340,618 B sha256 88d2abb7a73656a8585517bc3ec887a5a335aaf41d94954e1c75c4eda80b2c21。 |
| 单位工程模式增强：炮塔独立窗口 / 原游戏腿部移动动画 / 腿部节点绑定（pn47） | ① 炮塔独立窗口：工程模式顶栏新增「炮塔窗口」；独立遮罩窗口按炮塔切换（自动滚动到当前炮塔，标主/隐/子），单独显示所选炮塔图像（基点居中、按炮塔朝向旋转、隐藏炮塔半透明）、炮塔基点十字、炮塔朝向线、虚线射程圈与黄色开火点准星；支持双指缩放/平移/双击复位、直接拖动黄色准星改 barrelX/barrelY（炮塔局部坐标逆旋转）、炮塔朝向滑条（0–360°，isFixedFiring 禁用跟随单位朝向）、barrelX / barrelY / barrelHeight 滑条+±1 微调、炮塔 ΔX/ΔY 微调、重置开火点/重置炮塔；与主体画布共享 scene（Δ 仅预览不改 INI）；硬件返回/关闭先退出炮塔窗口。② 腿部移动动画取自原游戏 LegModule：解析 `[movement]` moveAccelerationSpeed / moveDecelerationSpeed / moveSlidingMode，场景 tick 按 CombatUnit.update 加速/减速并计算 `getVelocityOffset(15)` 腿目标预测；腿单位 moving 动画标记 `proceduralLegWalk`（保留身体帧循环时长 `loopTracksDuration`，总时长至少 240t），没有 animation_moving_* 的腿单位自动生成虚拟 `moving · LegModule步态` 动画节；动画编辑器可播放/拖动时间轴，60Hz 确定性重放原游戏 LegModule.onUpdate（起步加速、落脚/抬腿、heightSpeed、moveWarmUp、hardLimit、neighbour 限制、rotateSpeed）；播放页「移动」与右上角单位预览面板均对腿单位实时播放原游戏步态（bug_melee_t31 身体 0..2 帧 18t 循环 + 4 腿步态、experimental_spider 6 腿步态与加速起步实测）。③ 腿部节点绑定显示：绑定开关改为「节点绑定」；每个可见腿绘制静息位置 R（菱形，positionX/Y 旋转）、附着点 A（实心圆+外环，attachX/Y 旋转）、当前足 F（圆环+十字，currentX/Y−height−z）、目标 T（空心圆/抬腿橙色，targetX/Y），以及 body origin→attach 虚线、attach→foot 实线（LegModule.drawLegs 拉伸端点）、foot→target 步进虚线、相邻腿绑定线（neighbourIndices 紫色虚线，选中腿高亮并标「邻 Lx」）；节点标签 L1..Ln（重合附着点自动错开），选中腿显示「附着 A# / 静息 R# / 目标 T# / 足 F# / 邻居」；构成详情列出节点坐标、邻居绑定、stepping 与当前移动速度。真机验证（vivo 10AD8R0Q7C000EM，versionCode 47 / pn47）：experimental_spider 预览面板与工程模式移动/动画页 LegModule 步态行走、moving 240t 时间轴播放、炮塔窗口显示 mainCannon 独立炮塔图并拖动黄色准星 barrelY 16→22.58、90° 旋转、关闭/返回键回工程；bug_melee_t31 三帧 moving 循环 + 4 腿步态、L1..L4 重合附着标签错开显示；节点标签/邻居线/静息-目标-足节点与详情坐标；测试：REGRESSION cases=77 failed=0；release 4,357,002 B sha256 ec9c533bca7721940c3ec4c4f2c8b1e98855feeedcb7e956a3966fb1254f6956。 |
| 单位工程模式保存修改（pn48） | 工程模式顶栏「保存」（炮塔窗口顶栏同步提供）把预览调整写回当前单位 INI：① 本体 Δ → `[graphics] image_offsetX / image_offsetY`（按 RW 源码 integer 四舍五入）；影子 Δ → `shadowOffsetX / shadowOffsetY`；炮塔 Δ → `[turret_X] x / y`（÷ globalScale）；开火点 Δ → `barrelX / barrelY / barrelHeight`（若该炮塔节用 `size` 代替 barrelY，则改写 `size`，避免 RW 源码 barrelY 与 size 共存报错）；腿/臂 Δ → `[leg_N]/[arm_N] x / y`（按单位朝向反旋转回腿局部坐标）。② 行级文本编辑保留 BOM / CRLF / 行内注释与其余格式：已有键原位替换不重复、缺失键插入对应节末尾、隐式炮塔等缺失节自动追加。③ 写回走 `NativeBridge.nativeReplace` 单步可撤销，随后保存文档、刷新编辑器、失效 RW 单位缓存并重置预览 Δ 重新加载；无对应 INI 字段的修改（背图偏移）与无修改均给出提示；保存结果通过工程模式内顶部通知条显示（不被全屏 Dialog 遮挡）。真机验证（vivo 10AD8R0Q7C000EM，versionCode 48 / pn48）：experimental_spider 同时调整本体+腿 leg1+mainCannon 开火点后保存，通知「已保存工程修改：本体偏移、开火点 mainCannon、腿 leg1」，INI 实测 `image_offsetX: 8` / `image_offsetY: 5` / `[turret_mainCannon] size: 19.166` / `[leg_1] x: -43.348 y: 8.705`；再次拖动本体保存仅原位更新 `image_offsetX/Y 18/8`（不重复键）；无修改时提示「工程模式没有需要保存的修改」；测试：REGRESSION cases=77 failed=0；release 4,373,386 B sha256 57118fa2094ded8a613cedc205d2b3e7a9e4e609f730bdddf1ae7a4fb5cbc3e9。 |
| 进度条与滑动条重做（pn49） | 统一扁平控件样式（`MediaWidgets.kt`）：① 新增 `FlatSlider` 替换工程模式全部 Material Slider（播放页朝向 0–360°、动画页时间轴、炮塔窗口炮塔朝向与 barrelX/barrelY/barrelHeight）：6dp 圆角胶囊轨道 + 细分刻度缺口（角度 30°/参数 8 档）+ 带深色分离环的圆形滑块（按压缩放 + 柔和光晕）、点击跳转与拖动、支持禁用与语义进度范围。② `FlatSeekBar`（音频播放器）与 `FlatProgressBar`（音效转换 / 软件更新）同步新样式：进度条改为 10dp 内凹胶囊轨道 + 1dp 细描边 + 2dp 内缩高亮填充、最小圆点起步、缓动动画；设置与软件声明页的更新下载进度、背景预览 mock 进度条全部改用 `FlatProgressBar`。③ 浏览器加载进度条改为 3dp 圆角轨道 + 高亮填充；翻译弹窗加载指示改用 `FlatSpinner`（移除 Material CircularProgressIndicator）；画布/HSV 渐变滑条手柄由白色细框改为圆角白芯 + 深色描边。真机验证（vivo 10AD8R0Q7C000EM，versionCode 49 / pn49）：工程模式「播放」朝向滑块点击 0°→221° 即时生效且旋转预览、炮塔窗口橙色朝向滑条与红色 bX/bY/bH 滑条、动画页青色时间轴（LegModule 步态播放）、音频播放器 FlatSeekBar、音效转换进度条 0%→61% 内凹胶囊填充；测试：REGRESSION cases=77 failed=0；release 4,340,618 B sha256 47b592ae4b2833276714f67f38e200bfec489d17cd4869abf1e4c0e50e4b52fc。 |
| 展开文件夹 / 侧面代码表置顶聚焦（pn50） | 展开类列表改为「置顶单层聚焦」：① 文件浏览器与编辑器左侧文件夹抽屉：初始显示「根目录 · 存储位置」总览（各存储入口收起列出）；点按根目录或文件夹即展开——列表只显示该文件夹（置顶第一行，根目录样式面板 + 目标标记）和它自己的子文件夹/文件，其他根目录/同级项全部隐藏；点按子文件夹即进入下一级，新文件夹成为置顶项；底部「上一级」/系统返回/点按置顶文件夹回到父文件夹聚焦，在根目录时返回根目录总览；路径跳转、抽屉位置/快捷文件夹、后退/前进、新建文件/文件夹、导入、重命名/移动/删除、打开压缩包根同步更新聚焦状态；「全部收起」回到总览；路径栏总览显示「根目录 · 存储位置」（点按编辑仍预填当前实际目录，长按复制实际路径）。② 侧面代码表：非搜索态展开分类时只显示该分类（分类头置顶）+ 其代码行，隐藏其他分类；顶栏显示「← 返回全部分类」，再点分类头 / 返回全部分类 / 系统返回回到全部分类列表，再按返回关闭侧栏；搜索态保持匹配分类全部展开并支持手动收起。真机验证（vivo 10AD8R0Q7C000EM，versionCode 50 / pn50）：文件浏览器总览仅 3 个根（无目标标记）、进入内部存储仅其置顶+子项、进入子文件夹置顶替换、系统返回与顶部文件夹点按返回父级、「上一级」在根目录返回总览；编辑器抽屉进入应用工作区/samples 聚焦与文件打开；代码表展开 [core] 仅显示 [core] 置顶+181 条代码、返回全部分类、系统返回逐级退面板。测试：REGRESSION cases=77 failed=0；release 4,340,618 B sha256 f592532b3925e380bf1d40aa3be36d90b6c15ecbe01004246b3a344cd33bef3c。 |
| 背景设置裁剪/竖屏手机预览 + 图标整理（pn51） | ① 背景设置小窗预览改为手机竖屏比例（360×804 参考尺寸按单倍密度缩放，含状态栏与底部手势条，显示完整界面 Mock，不再横屏示意）；② 「图片显示」改为「进入选择裁剪区域」入口，新增选择裁剪区域弹窗：手机竖屏比例裁剪预览（拖动/双指缩放、九宫格与四角框）、显示方式选择（填充裁剪 / 完整适应 / 拉伸铺满）、缩放调整（FlatSlider + −/+ 与重置）、选择图片/完成按钮；新增裁剪区域持久化（crop_scale 1..3、crop_pan_x/y -1..1），`BackgroundImageLayer` 按裁剪区域渲染并同步到编辑器/文件管理/媒体背景、小窗预览与全屏预览，导入新图重置裁剪，恢复默认清空；③ 去掉世纪工艺应用图标预设与品牌标识：移除 Manifest `LauncherCentury`、`ic_launcher_century*` 资源与颜色、`CenturyBrand.kt`、`AppIconManager` 预设切换及设置页「默认/世纪工艺」图标卡（保留自定义图像快捷方式），`ensureApplied` 只强制启用 `LauncherDefault` 并尝试禁用旧 Century alias；软件声明与致谢弹窗不再显示世纪工艺品牌 logo（endmce 致谢名单保持仅制作者）；④ 应用图标 logo 阴影由白灰渐变改为单色柔和阴影（保留 logo 投影，去掉顶部白色渐变），重新生成 5 档密度 ic_launcher / round / foreground / background / monochrome。真机验证（vivo 10AD8R0Q7C000EM，versionCode 51 / pn51）：背景设置小窗竖屏手机 Mock、进入选择裁剪区域弹窗、选图导入（test_bg.png）后裁剪预览拖动与 1.00×→1.40× 缩放、摘要同步「填充裁剪 · 1.40×」、编辑器与小窗预览实时同步裁剪、恢复默认清理；设置「应用图标」仅自定义图像；软件声明无世纪工艺 logo；设备应用抽屉 endmce 图标单色阴影。测试：REGRESSION cases=77 failed=0；release 4,311,734 B sha256 c9d0f38a762a2792ed1eec6d0631d4ff4b5f981c812297bc498afc0858a5a817。 |
| 默认图标横线长度对齐 endpix（pn52） | 重新生成 endmce 五档密度图标（ic_launcher / round / foreground / background / monochrome）：星星与 `</>` 保持不变，两条横线长度改为与 endpix 侧一致——长横线 432 空间宽 70（bbox x124..192）、短横线宽 27（bbox x203..228），线粗 18、两条间距 10、短横线与星星间距 10，与 `</>` 左右边对齐；logo 保持单色柔和阴影（rgb 70、alpha 0.72，无渐变）。真机验证（vivo 10AD8R0Q7C000EM，versionCode 52 / pn52）：设备应用抽屉 endmce 图标长横线加长、短横线收短，星星不变，与 endpix 图标横线比例一致。测试：REGRESSION cases=77 failed=0；release 4,310,534 B sha256 bd1581cc913d0c0fb0a98100d842ee6b27a53e464b0978f20bc4a81e2a1f339e。 |
| 浏览器简洁主页 + 爱给网音效捕获转 OGG（pn53） | ① 浏览器主页精简：移除品牌标题/副标题、快捷访问标题与三条提示卡，只保留搜索栏（占位「搜索或输入网址」+ 搜索引擎切换）与快捷站点网格；② 爱给网（aigei.com）音效捕获：页面加载后注入媒体钩子（包装 `HTMLMediaElement.play` / `Audio` 构造，监听 play/playing/pause/ended 并 800ms 轮询，点击卡片时记录 `.title-name` 作为曲名），正在播放音频时在网页右下角弹出「捕获音效」悬浮胶囊，播放结束/暂停/切页/回主页自动消失；点击胶囊打开捕获弹窗：显示正在播放曲名、音源 URL 与时长、固定输出 `OGG (Opus) · 128 kbps · 立体声`、导出文件夹（默认 Download，可点「选择文件夹」用文件夹选择器选目录并记住）、「捕获并转换」与「完成」；捕获流程：直接下载正在播放的音源（带当前 UA / Cookie / Referer，blob:/data: 走网页 fetch 分块 base64 桥回传）→ `AudioConvert.probe` 校验 → `AudioConvert.toOgg` 转 OGG → 写入所选文件夹（重名自动加 (1)），进度条实时反馈。真机验证（vivo 10AD8R0Q7C000EM，versionCode 53 / pn53）：简化主页；aigei 首页列表点播「叮的一声」→ 右下角「捕获音效」胶囊 → 弹窗显示「正在播放 · 叮的一声」、音源与导出目录 → 选择 `endmce_capture_test` 文件夹导出 → `叮的一声.ogg` 35,601 B / 2.1s（OggS + OpusHead 校验）；第二首「脚步声」→ `音效素材.ogg` 73,520 B / 4.3s（后改为点击标题命名）；播放结束后胶囊自动消失。测试：REGRESSION cases=77 failed=0；release 4,310,534 B sha256 e74d713b8d503ccfe7460bdb62bec8eb7f6f9b5bf8081a6103ffe1483a488da5。 |
| 轻量编辑器灰度开关 + 棋盘格/网格线样式（pn54） | 轻量图片编辑器「更多工具」：① 灰度模式改为可开关的显示预览（`grayOn` + `ColorMatrixColorFilter` 仅对画布图层去饱和，不改像素、不产生撤销、不影响保存状态；再点一次恢复彩色）；② 新增显示样式设置：棋盘格两种颜色（A/B 色块，点按打开调色板/HEX 选色，默认 `#3A3A3A` / `#2B2B2B`）与格子大小（2–20dp 滑条，默认 5dp，动态重建棋盘格 shader）；网格线颜色（色块选色，默认 `#30FFFFFF`）与线宽（1–6px 滑条，默认 1px）；所有调整即时重绘画布，仅作用于显示不写回图像。真机验证（vivo 10AD8R0Q7C000EM，versionCode 54 / pn54）：轻量编辑 16×16 四色测试图，灰度开→画布变灰（标题仍「已保存」、无撤销步骤）→关→恢复彩色；棋盘格 A 改红、格子调 16dp；网格线改黄、线宽 4px，即时生效，面板在 1080×2388 屏完整展示。测试：REGRESSION cases=77 failed=0；release 4,310,534 B sha256 d3f44f3ef59f9317a36b9bdccd9105e779aff72de7581dfd2039c64c3f118a39。 |
| 轻量编辑器圆角方形按钮阴影完整显示（pn55） | 修复圆角方形按钮底部柔和阴影被裁剪/盖住：① 更多工具「棋盘格颜色 A/B」「网格线颜色」小色块原用 `pressable`（graphicsLayer）包住内部 `LightCheckerSwatch` 阴影导致阴影被裁到按钮边界——改为 `LightCheckerSwatch` 内置 `clickable`（点击层在阴影之后、置于 clip 内），阴影完整显示且点击正常；② 左工具列与右调色板列间距 4→8dp、列高统一 300dp（顶部对齐，可见 6 格），底部按钮阴影不再被下一按钮/滚动视口裁掉；③ 底栏高 46→54dp，38/40dp 按钮上下留 ≥7dp，底部阴影不被底栏/窗口裁掉；④ 子菜单 `LightSquareGrid` 行距 4→8dp、图形子菜单行距 6→8dp，上一行按钮底部阴影不再被下一行盖住。真机验证（vivo 10AD8R0Q7C000EM，versionCode 55 / pn55）：更多工具面板完整显示、三个小色块阴影完整且可点开调色板；左工具列/右调色板/底栏按钮底部阴影完整、与 100% 胶囊一致；16×16 测试图灰度与配色功能回归正常；模拟器同步验证。测试：REGRESSION cases=77 failed=0；release 4,310,534 B sha256 6e17994d3ee41b1d6c849d233038f6becf552548a8a86495a47dd3e298eb658c。 |
| 文件浏览器路径栏左右按钮对齐（pn56） | 文件浏览器顶栏路径条左右两个按钮（左侧「打开位置与书签侧栏」、右侧「更多操作」）由 44dp/20dp 图标改为 40dp/18dp 图标，与中间 40dp 路径条等高、上下边缘对齐；编辑态路径输入框（40dp）及清除/跳转小按钮、错误提示条左右缩进（50/48dp）同步适配。真机验证（vivo 10AD8R0Q7C000EM，versionCode 56 / pn56）：文件浏览器总览/聚焦路径栏左中右三块等高（40dp）完整对齐，点按路径进入编辑态输入框与左右按钮同样对齐。测试：REGRESSION cases=77 failed=0；release 4,310,534 B sha256 cd36261157362594136999aaf6d70d5d7631d0760a7649182b8071e113cb3806。 |
| 代码编辑模式多行 select() 误报修正 + 模组报错类型审核（pn57） | 审核 `rustedWarfare/units/.生存竞技5_G1_标准版.rwmod`（24 个代码文件，22 个有效校验文件）：① 语义校验器 `RwValidator` 全部 0 issue；② 语法高亮器审计发现 60 个红色错误色 token——其中 33 个 `Tag`（未匹配括号红字）全部是 `"""…"""` 三引号字符串内的多行调用/分组括号跨行闭合（`select(`、`createMarker(`、行首 `(` 等）被按「单行必须匹配 `)`」误判，另 27 个 `Constant` 是模组作者用 `#!` 写的红色标题注释（`.Rw_Shell` 语法定义本意）；③ 修复 `rust/endmce-core/src/syntax.rs` 的 `lex_rw_triple_content`：三引号字符串内未在本行闭合的 `name(`/`(` 不再输出红色 `TokenKind::Tag`，继续按字符串内容着色（单行代码里未闭合 `x = bar(` 仍保持红字报错回退）；`#!` 行保留原红色斜体下划线标题样式。新增 Rust 回归测试 `rw_shell_multiline_select_inside_triple_string_is_not_error`（含 select 跨行、三引号首行未闭合调用、行首分组括号、`#!` 保留）。真机验证（vivo 10AD8R0Q7C000EM，versionCode 57 / pn57）：编辑器中 `.单位数据/.存活单位/.存活玩家/.动作状态.txt` L47/L51 的 `select(` 由红字恢复为正常字符串色，L38 `#!获取守护使用条件` 保持红色标题样式；修复后全模组高亮审计 Tag=0、仅余 27 个 `#!` 标题。测试：`cargo test -p endmce-core` 32 passed；`rw_selftest` REGRESSION cases=77 failed=0；release 4,310,518 B sha256 fca8851108f2053caae05f6ec4a5158e98fb2ea210784a279238f450967bc826。 |
| 应用内更新安装权限引导（pn58） | 修复应用内「检查更新 → 立即安装」在未开启「安装未知应用」时被 Android 直接重定向到设置应用信息/安装未知应用页、原因不明的问题：`UpdateHub.install` 先检查 `PackageManager.canRequestPackageInstalls()`，未授权时在更新面板显示「请开启 endmce 的「安装未知应用」权限，返回后自动继续安装」并显式打开 `Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES`（package URI，失败回退无 data 的同一页）；授权返回后 `AppState.onAppResume → UpdateHub.onAppResume` 自动继续打开系统安装器（APK 校验失败则回到下载提示）；已授权时仍走原 FileProvider + ACTION_VIEW 安装器流程，已是最新版本时清理待安装标记。真机验证（vivo 10AD8R0Q7C000EM，versionCode 58 / pn58）：安装 pn58、正常启动无崩溃，更新状态正常；`REQUEST_INSTALL_PACKAGES` 在 vivo 默认 AppOps 为 default（`canRequestPackageInstalls()` 为 false），即用户遇到跳设置的根因。测试：REGRESSION cases=77 failed=0；release 4,310,518 B sha256 a5f98cfc03d01b741ffd38e9ff9965a1476895183d4c0165d75d15258523909a。 |
| Android 17 受限设置授权引导（pn59） | Android 17 对侧载应用启用 Restricted Settings（受限设置），`MANAGE_EXTERNAL_STORAGE`/`REQUEST_INSTALL_PACKAGES` 等特殊权限需先在「应用信息」右上角 ⋮ →「允许受限设置」确认后才能授权；未解除前直接跳「所有文件访问」页无法开启，用户表现为「一使用就弹到权限界面且无法使用」。修复：① 新增 `Android17PermissionGuideDialog` 扁平引导弹窗（标题「Android 17 文件访问授权」，3 步：打开应用信息→⋮ 允许受限设置 / 返回点打开所有文件访问 / 开启开关；含“无该菜单说明本机未启用受限设置”提示），按钮「打开应用信息」（`ACTION_APPLICATION_DETAILS_SETTINGS` package URI）、「打开所有文件访问」、「关闭」；② AppState 新增 `openAppInfoSettings()`、`requestAllFilesAccess()`（`Build.VERSION.SDK_INT >= 37` 时弹引导，否则直接打开所有文件访问）、`allFilesGuideDialog` 状态；文件浏览器 `requestAccess`、`openBrowserPlace`、快捷目录 `onQuickFolderClick` 全部改走 `requestAllFilesAccess()`；`AppRoot` 在授权成功后自动关闭引导；③ 文件浏览器权限横幅在 Android 17 改为提示「Android 17 需先在应用信息右上角 ⋮ 允许受限设置，再开启所有文件访问」；④ UpdateHub 安装权限在 Android 17 先引导打开应用信息（持久化 `a17AppInfoGuided`），返回后按提示再开启「安装未知应用」，随后自动继续安装；下载完成后的安装器启动改投递主线程（`ui { install(...) }`）。真机验证（vivo 10AD8R0Q7C000EM，versionCode 59 / pn59，Android 15 回归）：安装启动正常、编辑器/文件浏览无崩溃；Android 17 实机受限设置流程待有设备时验证。测试：REGRESSION cases=77 failed=0；release 4,326,902 B sha256 7c0c5c1b3f2495d7c832492fd7af5618e5a29b5b77dbed28ab00fc01697b0f96。 |
| Android/data 无线调试 ADB 访问（pn60） | 无需 Root / Shizuku 访问 Android/data 与 Android/obb：基于 LibADB（`libadb-android:3.1.1` + `sun-security-android:1.1` + `hiddenapibypass:6.1`）内置无线调试客户端：① 配对：`PrivilegedAccessDialog`「打开无线调试」+「配对通知输入」发送带 RemoteInput 输入框的通知（系统配对弹窗切走会取消配对，所以让用户在通知栏直接输入 6 位配对码），`PairingReplyReceiver` 后台 `AdbMdns(_adb-tls-pairing)` 发现端口 → `pair()` → 发现 `_adb-tls-connect` 直连并保存 host/port；② 自动重连：`tryReconnect` 先 saved host:port 直连（2.5s）失败再 mDNS 5s 发现并更新，`PrivilegedFs.MODE_ADB=3`，通知栏配对可跨进程；③ 命令通道：`shell:<脚本>` 非交互执行 + 唯一完成标记；④ 性能修复（vivo 关键坑）：逐项 stat/basename/base64/tr/printf 每次 fork 约 30ms，100+ 项目录超过 8s 超时——列表改为 `stat -L -c` 单次批量 + 纯 shell 循环（`read`/`case`/参数展开）+ 尾部统一 `base64 -w 4000`（2 个外部进程），读取改为 `base64 -w 4000` 避免 PTY 逐行与换行转换；写入按 64KB 分块 base64 heredoc + 自动 `.bak`；⑤ 手动断开/状态实时轮询。真机验证（vivo 10AD8R0Q7C000EM，versionCode 60 / pn60）：通知栏回复配对码成功连接；重装/重启后从保存的 192.168.88.241:46655 自动重连；Android/data 列出 102 项（单次 exec ~5200B base64 约 65ms）；打开 `com.example.endtest/files/hello.txt` 读到 `hello-vivo`；编辑后保存写回 `hello-vivo!` 并生成 `hello.txt.bak`。模拟器（Android 16）验证 122 项目录（~80ms）及 41KB 文本/PNG 读取。测试：`rw_selftest` REGRESSION cases=77 failed=0；release 7,569,192 B sha256 882566eb6498e4effcee4eab4d4b6456c3b7991da8917cdf11a4c6b4c78b0ad6。 |
| 编辑 | 点击定位光标、IME 输入（中文带组合态浮层）、撤销 / 重做（连续输入与退格自动合并，保存点精确判定脏状态）、Tab、回车自动继承缩进、括号 / 引号成对插入、方向键 / Home / End、底部快捷键条（含「粘贴」） |
| 可配置底部快捷功能栏 | 「设置 → 快捷功能栏 → 编辑快捷栏…」：当前按钮实时预览 + 列表，可**添加 / 删除 / 上下调整顺序 / 恢复默认**；每个按钮独立配置**短按**与**长按**（短按必选、长按可为「无」），绑定支持 **文本输入**（任意字符，附常用括号/符号快捷插入；成对括号/引号插入后光标自动停在中间）或**行为**（22 种内置操作：插入 Tab、换行、粘贴、复制、剪切、全选、撤销、重做、方向键、行首/行尾、退格、前删、保存、查找、跳转到行、代码表、字体大小、模组代码补全开关）；可设置**显示名称**，留空时默认显示按钮输入（文本原样或行为标签，如 `zz` / `Tab` / `↵`；无输入时兜底「按键」）；长按带震动反馈；配置 JSON 持久化到 `endmce_prefs` 的 `shortcutBar`，清空全部按钮时编辑区显示「快捷栏为空 · 前往设置添加」；选中文案时的上下文字快捷条（剪切/复制/翻译/粘贴/全选/取消）不受影响。默认 31 个按钮与原快捷键条一致 |
| 文件管理底栏（pn7，m4 设计） | 文件树下方固定操作栏：**后退 / 前进 / 上一级 / 新建文件 / 新建文件夹**。后退/前进基于目录历史栈（任意新导航会截断前进历史），`上一级` 按工作区/存储根/压缩包虚拟路径边界自动禁用；新建文件支持**任意文件名 / 任意扩展名 / 多后缀 / 无后缀**（不自动补 `.txt`），创建后文本类自动进编辑器，媒体/压缩包容器仅刷新列表并提示「已创建」；新建对话框实时显示位置且空名禁用「创建」；底栏按钮弹簧按压、禁用态渐变、窄屏单行省略 |
| 紧凑文件树（pn8，m4 调整） | 文件/文件夹/root 行高 54→34dp、hint 36→26dp；由两行改单行（名称 12.5sp + meta 9.5sp 右侧单行省略）；文件夹/文件徽标与缩略图 32→22dp、chevron 槽 24→16dp；每级展开缩进 15→8dp、参考线起点 13→9dp、行首 8→6dp、footer 28→14dp。一屏可显示约两倍条目、层级展开更紧 |
| endpix 图像编辑桥修复（pn9） | 「endpix 编辑」改为**内容 URI 优先的双通道传输**：图像先复制到 endmce 私有缓存 `cache/endpix_bridge/`，通过 `FileProvider` 生成 `content://` URI 并随 Intent 授予 endpix 读写权限（同时用 `ClipData` + `<queries>` 保证授权送达），附带 `loadUri` / `endmceTargetUri` 及旧版兼容的 `loadPath` / `endmceTarget` Download 暂存路径（直写失败时回退 MediaStore Downloads）；文件名清洗并截断，避免特殊字符/过长路径。endpix 侧（pn624+ 工作树）同步支持 `loadUri` 内容 URI 加载与 `endmceTargetUri` 写回（不再需要端侧共享存储权限），保存返回后 endmce 可通过内容 URI/缓存文件读取并写回原图。解决 Android 16/17 或未授予 endpix「所有文件访问」时 endpix 报「加载失败」的问题 |
| 快速目录 QQ/TIM（Android 16/17 修复） | 「RW mods / TIM 下载 / QQ 目录」快捷目录改为**后台线程异步解析与跳转**：不再在界面线程执行 `su` / Shizuku（根探测先 `waitFor` 再读输出、Shizuku `waitForTimeout` 8s 保护、模式缓存 2.5s），杜绝点击卡死；候选路径覆盖公有 `Tencent/TIMfile_recv|QQfile_recv`、`Android/media/...`、`Download/QQ|TIM` 与 Android 11+/16/17 实际使用的 `Android/data/com.tencent.mobileqq|tim/.../Tencent/...`（含 `files/` 变体，并支持浅层自动查找）；Shizuku 权限弹窗返回后自动重试定位，Android/data 无 Shizuku/Root 时给出明确提示不卡死；跳转后自动展开祖先目录并把文件树滚动到目标行（多次重试直至可见）。注：Android 16/17 上 QQ/TIM 下载位于系统受限的 Android/data，按系统规则仍需 Shizuku 或 Root 才能读取 |
| 媒体查看界面（pn7 重做，m4 设计） | 图像/视频/音效打开界面全面重做：统一顶栏 + 舞台区 + 底部可收起信息卡（折叠/展开保留尺寸/分辨率/时长/大小/格式/修改/完整路径；折叠时仍显示摘要）。图像：全区域查看、双指缩放/拖动/双击 2.5× 动画、适应窗口按钮、缩放百分比胶囊、2.8s 手势提示、GIF/WebP 动图、endpix 编辑。视频：TextureView+MediaPlayer 保持比例、点击画面播放/暂停、中央大播放键淡出、底部自绘进度条+时间、播完重播、亮屏、错误卡片。音频：扁平旋转唱片（播放时才转）+律动声波条、标题、真实格式探测（实际容器/编码/采样率/声道/时长/码率）、扩展名不符 Warning 胶囊、Seek/±5 秒/重播，顶栏与播放器内均有「音效转换」入口 |
| 图像防模糊化（pn10） | 图像查看器写入 Drawable 前调用 `setFilterBitmap(false)`：缩放/放大查看图像（尤其像素画/游戏素材）时关闭双线性过滤，改用最近邻采样保持像素边缘锐利、不糊；静态 PNG/JPG/WebP 与动图均生效，endpix 编辑返回重新加载后同样锐利 |
| 星盘金主题 + 动态背景（pn11，m4 设计） | 全局改为「黑 + 古金」主题：`Theme.kt` Palette 重做（Ink #070605、Panel #0E0C0A@85%、TextHi #F2E4C4、Accent #D9B56A、Line 金 14% 等），语法高亮改单色金/米金层次，文件类型色改暖金家族；`AstrolabeTheme.kt` 全屏 Canvas 自绘动态星盘（左侧八芒罗盘星为圆心、巨大同心刻度环偏右展开、6 组黄道星座连线与英文星座名、散星与暗角；外圈 1.8°/s/内圈反向 1.125°/s/星座 0.75°/s 旋转，星点闪烁、约 14s 一颗流星；三层静态缓存 + 仅旋转/闪烁重绘，~30fps/15fps 限帧，不拦截触摸）；`EndmceRoot` 最底层铺背景，文件管理根容器/工具栏/列表透明透出星盘，编辑器代码区用 80% 暗金遮罩隐约透出星盘，媒体舞台保持内容正确显示，对话框/面板/底栏半透明暖黑 + 金色描边 |
| 内置纠正化音效转换（pn7） | 音效查看器内「音效转换」：按文件头+轨道探测真实格式（扩展名不符时提示并纠正，如 `.mp3` 实际 WAV → OGG/WAV）；输出 **OGG（Opus 48kHz）** 或 **WAV（无损 PCM16 保留源采样率/声道）**；OGG 五档：最强压缩 24kbps 单声道（默认）、高压缩 64、均衡 128、高音质 192、极致 320（非最强保持源声道），显示规格/预计大小；转换在同目录生成不重名文件（重名自动 `(1)`，支持普通目录、Android/data 高权限目录与压缩包虚拟路径），进度条、成功卡片（输出名/路径/打开转换结果）、失败提示；`AudioConvert` 用 MediaExtractor/MediaCodec/MediaMuxer 本地文件路径实现。真机验证：2s 44.1k 立体声 WAV 假 `.mp3` → OGG 最强压缩 24kbps 单声道 9,184B（Opus 48kHz 单声道 00:02，可播放），OGG→WAV 得到 RIFF PCM16 单声道 48kHz 193,340B |
| 笔尖形选区光标 + 「待填入」助手（pn7） | 编辑器选区手柄改为**笔尖形（fountain-pen nib）**：笔尖锚定字符边界、笔身在下，带中缝与气孔；拖动时把手指位置通过笔尖抓取偏移映射回文本（不再因笔身在下而跳行），记录拖拽另一端点绝对位置（交叉/收拢后仍可继续拉选），按最近手柄命中，边缘自动滚动，按下高亮当前手柄，松手保留选区。光标位于 RW 字段行或存在选区时显示**光标助手卡片**：顶部预览当前行代码（选区或字段值高亮、光标位置竖线），下方「待填入」按钮，点击展开显示该字段按代码表推导的允许填写内容与快捷值（boolean true/false、enum/enum(s) 选项提取、integer/enum、time 0/0s/0.5/1/1s、techLevel 0–3、strictLevel 0–1、color 模板、price(s)、logic、特殊值 IGNORE 等；未知字段亦提示）；点选选项直接替换该行值并保留注释/缩进，一步撤销；展开时暂时收起右下角代码检查面板避免遮挡 |
| 选区与剪贴板（MT 手感） | 长按选词 / 双击选词（震动反馈）、蓝色选区高亮 + 水滴形拖拽手柄（`CodeEditorView.handlePath`：尖端锚定选区边界、下方圆球 + 真实双层扁平投影 + 白色中心钉点，替换原先「线+圆圈」简版；可分别拖动锚点与焦点，28dp 命中半径）、选区下方快捷键条自动切换为「剪切 / 复制 / 翻译 / 粘贴 / 全选 / 取消」；输入、回车、退格、删除、粘贴均按「替换选区」语义处理（Rust 单步撤销）；无选区时也可用键条「粘贴」或菜单「全选」 |
| 选中文字翻译 | 选区快捷条「翻译」→ 宽版 `TranslateDialog`：本地 detectLanguage 自动判断源语言（中/日/韩/英）并默认译为英文或简体中文，可切 简体中文 / English / 繁體中文 / 日本語 / 한국어；`TranslateHub` 后台线程调用**免密钥免费接口**并按序自动回退：① B站 Index-Translate（`index-translate.bilibili.com/v1/chat/completions`，模型 `Index-Translate-35B-A3B`，`enable_thinking=false`，中文 prompt，1800 码点分块）② 360 翻译（仅英→简中，`fanyi.so.com/index/search` `pro: fanyi`）③ MyMemory（`api.mymemory.translated.net/get`，440 字节分块）④ Google gtx（`translate.googleapis.com/translate_a/single`）。长文本按行/码点分块并保留换行与首尾空白；结果缓存 LRU 48 条；译文框可选中文本，提供「复制译文」与「替换选中」（写入编辑器，一步撤销）；加载/失败重试/来源徽标（如 B站翻译）状态齐全 |
| 编辑页右上角菜单（精简） | `ui/EditorMenu.kt` `FlatGroupMenuDialog`（分组 + 二级页，沿用 16dp strong 底部柔和阴影）：一级 6 项——文件（另存为 / 导出…、全部保存）、跳转与显示（跳转到行…、字体大小、代码表）、更多…；二级「更多」收纳 全选、切换语言、模组代码补全、关于 endmce；查找/替换在顶栏放大镜、翻译在选区快捷条、关闭标签在标签栏 ✕、切换语言在状态栏语言行、代码表还支持右缘左滑手势；组间 1px 分隔线，二级页带返回行与返回键先回一级 |
| 查找与替换 | 实时查找、大小写敏感开关、全部匹配高亮 + 当前匹配强调、上一个 / 下一个、匹配计数、输入法「搜索」键跳下一个；**替换** 单处替换 + **全部替换**（后者一次编辑、一步撤销）；查找栏高度展开 / 收起动画 |
| 跳转与显示 | 「跳转到行…」（输入行号平滑滑行到目标行）、「字体大小」对话框（A− / A+，10–28sp，实时预览，SharedPreferences 持久化）、**双指捏合缩放字号**（10–28sp，以两指中点为锚点缩放，松手 toast 显示字号并持久化） |
| 编码与换行 | 自动识别 UTF-8（含 BOM）/ UTF-16LE / UTF-16BE / GB18030，保存时保留原编码与 BOM；保留 LF / CRLF；NUL 二进制文件拒绝并提示；单文件上限 256 MB |
| 长文档 | `samples/long_demo.rs` 为 15000+ 行（约 1.5 M 字符）的演示文件：只高亮 / 只渲染视口行，打开与滚动不卡顿 |
| 崩溃/后台防丢恢复 | **草稿自动保护**：`AppState` 维护 `filesDir/recovery/session.json` + `drafts/<md5(path)>.draft`（UTF-8 文本 + 光标位置 + 标签顺序/活动标签/界面状态）；所有写入走「同目录 `.tmp` + `fd.sync()` + 原子 rename」；编辑停顿 600ms 即防抖快照，连续输入由 2s 看门狗兜底（按 revision 去重），`MainActivity.onPause/onStop` 同步等待最多 650ms 立即刷盘；保存/撤销回干净/关闭标签自动删除对应草稿；进程被杀或崩溃后重启 `restoreRecovery()` 自动恢复所有标签页，未保存内容以草稿覆盖原文件（保持脏标记、光标位置，可直接继续编辑或保存），支持普通文件、`rwmod/zip` 虚拟条目与 Android/data 缓存副本，并通过 toast「已恢复 N 个未保存修改（崩溃/后台保护）」提示；原文件本身的保存仍由 Rust 核心 `io::write_atomic`（tmp + fsync + rename）与 `.bak` 备份保障 |
| 其他 | 14 种语言的菜单手动切换、另存为 / 导出（SAF）、全部保存、关于对话框；首次启动自动写入多语言示例文件 |

### 界面风格：ZCode 风格（zai-dark 设计令牌）

界面直接采用 ZCode 的 `theme-zai-dark` 设计语言（配色与层级取自 ZCode 桌面端样式）：

- **中性锌灰表面**：背景 `#161616`、顶栏/面板 `#202020`、卡片/输入/弹层 `#2B2B2B`、悬浮 `#363636`；
- **白色透明描边与状态层**：边框 `white 10%`、悬停 `white 5%`、选中 `white 10%`，1px 分隔线；
- **单一蓝色强调** `#4099FF`（选中、焦点、链接、光标、目标行左侧条），语义色：成功 `#46BF72`、警告 `#FF8A30`、危险 `#FF5C5C`、紫色 `#A888F2`、青色 `#42C8C8`；未保存 / 已保存状态点分别用警告橙与成功绿，搜索命中用 ZCode 的 find 配色 `#542500` / `#FF8A30`；
- **圆角体系** 6 / 8 / 12 dp（对齐 ZCode `--radius-sm/md/lg/xl`）：工具栏按钮、徽标、标签页 chip、输入框、对话框、提示条均为圆角卡片；
- **字体**：界面文案用系统无衬线（标题 SemiBold、正文 Medium），代码 / 路径 / 状态读数 / 快捷键用等宽；
- **文件类型徽标（扁平图标版）**：16% 彩色底 + 同色扁平线稿图标（`FileTypes.kt` 的 `FileTypeInfo(icon)` + `Theme.kt` 的 `IconBadge` / `FileTypeBadge`；文件树、书签侧栏、媒体顶栏统一使用）：
  - 源码 `</>`（语言配色：Rust 橙 / Kotlin 紫 / JS 金 / TS 蓝 / Python 青…）、JSON `{}`、Markdown 文档下箭头、Shell 终端 `>_`、配置/INI 滑杆、文本文档横线；
  - 图像山景画框、视频播放框（缩略图加载中/解码失败时仍显示对应类别图标，不再显示 IMG/VID 文字）、音频双八分音符（`Music` 图标同步重绘，音频播放器共用）、APK 安装包（箱体+盖子+下载箭头）、压缩包带拉链文件夹、PDF/DOC 文档、表格网格、PPT 投影仪、二进制芯片、未知文件（文件+问号，不再误显示 TXT）；
  - 媒体查看失败占位改为 56dp 红色 `IconBadge`（图像/视频类别图标）+「无法打开图像/视频」说明。
- 文件树用 1px 缩进参考线 + 旋转箭头（180ms 动画）+ 目标行左侧蓝条与「目标」圆角标；未授权时顶部显示圆角权限卡片，授权后自动消失。
- **行号栏自适应宽度**：`CodeEditorView.updateGutter` 按当前行号字符串实际宽度计算——位数 `max(2, lineCount 位数)` × `gutterPaint.measureText("0")`（行号字号 0.82×，随字号/双指缩放实时变化）+ 左右各 5dp 内边距；不再使用主字号字符宽度 + 8dp×2 固定内边距，行号栏明显收窄且随文件行数增减/缩放自动伸缩。
- **水平滑动范围 = 全文最长行**（不再受当前屏幕行限制）：Rust 内核新增 `Document::max_line_cells(tab_spaces)`（按编辑器同款等宽网格：tab 展开 4 格、CJK/全角/emoji 占 2 格，跳过换行符；按 `(revision, tab_spaces)` 缓存，滚动/绘制 O(1)，编辑后仅重算一次），JNI `nativeDocMaxLineCells` 暴露给 `CodeEditorView.docMaxCells`；`maxScrollX()` / `longestLineCells()` 与搜索跳转 `revealPosition` 均改用全文最长行与当前窗口最大值的较大者，因此即使最长行在屏幕外，也能左右滑到该行最右端。
- **应用图标**：自适应图标（`mipmap-anydpi-v26/ic_launcher.xml` + `ic_launcher_foreground.xml` + `ic_launcher_monochrome.xml`）：深灰背景 `#202020`，主体为粗圆头扁平 `</>` 代码标记——左括号强调蓝 `#4099FF`、右括号米白 `#F2F2F2`、斜杠紫色 `#A888F2`；同时提供 Android 13+ monochrome 单色层（主题图标）。

### 动效与手感（用户反馈「不够明显」后全面加强）

- **按压反馈**：所有按钮 / 键帽 / 菜单项 / 标签页 / 对话框按钮 / 语言行统一 `Modifier.pressable`：按压缩放 1 → 0.93（弹簧回弹 `dampingRatio 0.42`）+ 白色 24% ripple；文件树行保留 ripple + 长按震动；
- **文件树展开 / 收起**：`LazyColumn` 条目 `Modifier.animateItem`：子项淡入 260ms、位移改用 `spring(DampingRatioMediumBouncy, StiffnessMediumLow)` 带回弹、淡出 150ms；箭头旋转用 `spring(DampingRatioMediumBouncy, StiffnessLow)` 带回弹；
- **页面切换**：浏览器 ⇄ 编辑器 `AnimatedContent` 整屏 1/3 宽度滑入 + 淡入（进入 380ms / 返回 360ms，`FastOutSlowInEasing`），编辑器文档绑定 / 切标签时自定义 View 240ms 淡入 + 14dp 上浮；
- **子菜单 / 悬浮 UI 底部柔和阴影**（`ui/SoftShadow.kt`，与 endpix `EpEffects.epSoftShadow` 同算法同数值）：12 层外扩轮廓叠加模拟 `maxAlpha*(1-t)^2` 衰减，外扩半径 4.5dp、向下偏移 2.16dp，纯黑外部下方投影（无内阴影/渐变）；`strong=false` maxAlpha 0.58、`strong=true` 0.70；`elevation<=0` 关闭。应用于：`FlatDialog` 所有对话框（默认 8dp；非 wide 外层留 `SoftShadowRoom=8dp` 防 Dialog 窗口裁剪，wide 已有 14/24dp 余量）、`FlatMenuDialog` 与侧栏（16dp strong）、书签面板 / 代码表 / 编辑页文件抽屉（`RectangleShape` 朝内侧投影）、底部 toast 提示条（16dp strong）、以及 `CodeEditorView` 补全弹窗 Canvas 版 `drawSoftBottomShadow`。
- **对话框 / 菜单**：`FlatDialog` 从 0.84 缩放 + 上浮 28dp + 淡入，弹簧回弹（`dampingRatio 0.62 / 0.7`）；
- **编辑页**：标签 chip 背景 / 描边 / 文字颜色、保存与查找图标着色、已保存 / 未保存状态点均 `animateColorAsState`（160–180ms）；查找面板 `expandVertically + fadeIn` / `shrinkVertically + fadeOut`（190–240ms）；
- **查找跳转**：`revealPosition` 用 `OverScroller.startScroll` 平滑滑行（260–680ms 随距离自适应），并配合目标窗口预载保证水平落点准确；光标 530ms 呼吸闪烁。

---

## 二、架构

```
┌──────────────────────── Android 应用层（Kotlin + Jetpack Compose）────────────────────────┐
│ MainActivity → AppState（工作区 / 标签 / 导航 / 提示条）                                   │
│   ├─ FileBrowserScreen   展开式文件树（后台线程构建）、权限横幅、工具栏、目标目录栏、对话框  │
│   └─ EditorScreen        顶栏（撤销/重做/查找/保存/更多）、标签栏、状态栏、快捷键条、          │
│                          原生 EditText 查找框                                              │
│        └─ AndroidView → CodeEditorView（自定义 View）                                      │
│             只绘制可见行 + 可见列；处理触摸 / 惯性滚动 / 输入法 / 光标闪烁 / 搜索高亮         │
└───────────────────────────────────────┬──────────────────────────────────────────────────┘
                                        │ JNI：NativeBridge（36 个函数）
                                        │ 统一异常映射 + catch_unwind 兜底（panic → Java 异常）
┌───────────────────────────────────────┴──────────────────────────────────────────────────┐
│ Rust：endmce-jni（cdylib，libendmce.so）                                                   │
│   └─ endmce-core（纯 Rust，无 Android 依赖，可独立测试 / 复用到桌面 / CLI）                  │
│        ├─ buffer.rs     ropey 文本缓冲，所有位置 / 长度统一为 UTF-16 偏移                    │
│        ├─ languages.rs  14+ 语言定义（关键字 / 类型 / 注释 / 字符串 / 特殊规则）              │
│        ├─ syntax.rs     逐行词法状态机 + 增量 Highlighter（行 token 缓存）                   │
│        ├─ search.rs     基于 rope chunk 的流式搜索（不整篇拷贝）                             │
│        ├─ io.rs         编码 / BOM / 换行识别，原子保存（临时文件 + fsync + rename）          │
│        └─ document.rs   文档、撤销 / 重做栈、修订号与脏状态、光标、token 打包                  │
└────────────────────────────────────────────────────────────────────────────────────────────┘
```

### 目录结构

```
endmce/
├─ rust/
│  ├─ Cargo.toml                 workspace
│  ├─ endmce-core/               Rust 内核 + 测试（tests/engine_tests.rs）
│  └─ endmce-jni/                JNI 桥接（libendmce.so）
├─ app/
│  ├─ build.gradle               cargoBuild 任务（cargo-ndk）→ jniLibs → APK
│  └─ src/main/
│     ├─ java/com/endmce/app/
│     │  ├─ MainActivity.kt
│     │  ├─ AppState.kt          UI 状态与文件操作
│     │  ├─ core/NativeBridge.kt JNI 声明
│     │  └─ ui/                  Theme / Icons / FileTypes / CodeEditorView /
│     │                          FileBrowserScreen / EditorScreen / MediaScreen /
│     │                          RwCompletion / RwAnnotations / Dialogs / AppRoot
│     ├─ jniLibs/                cargoBuild 输出（gitignore）
│     └─ res/                    自适应图标、主题
├─ tools/gen_rw_completion.py    NDT-CT「单位代码」→ assets/rw_codes.tsv
├─ README.md
└─ LICENSE                       PolyForm Noncommercial 1.0.0
```

素材与语料：`app/src/main/assets/syntax/.Rw_Shell.mtsx` 为用户提供的默认装配语法定义文件（`.ini` / `.txt` / `.template`），Rust 内核 `LexMode::RwShell` 按其规则原生实现（避免运行时正则与回溯，保证确定性性能）；`app/src/main/assets/rw_codes.tsv` 由 `tools/gen_rw_completion.py` 从 NDT-CT 代码表生成（仅「单位代码」工作表）。

---

## 三、性能设计（为「最高性能」打底）

1. **文本存储**：`ropey::Rope`，插入 / 删除 O(log n)，永远不会出现「大字符串反复拼接」。
2. **增量语法高亮**：每行缓存 `(起始词法状态, token 列表)`；编辑只从改动行开始失效并惰性重算；
   只请求视口附近的行。打开 15000 行文件时**不会**先词法分析全文。
3. **按窗口取数**：`CodeEditorView` 只向 Rust 请求「视口前 10 行 ~ 视口后 12 行」的文本、token、
   行起始偏移（3 次 JNI 调用），滚动在窗口内不触发任何 JNI。
4. **渲染 O(可见行)**：固定行高；每行缓存 `DisplayLine`（tab 展开、宽字符列宽、UTF-16↔显示列映射）；
   超长行只截取可见列区间绘制；单帧只重绘 View 自身，不触发 Compose 重组。
5. **流式搜索**：按 rope chunk 扫描带重叠 carry，不把整篇文档拼成一个 String；高亮只取前 2000 个匹配。
6. **撤销内存有界**：`VecDeque` + 32 MB / 4000 步上限，超出丢弃最旧记录。
7. **实测（vivo V2314A / Android 15 / 120Hz，debug 包）**：
   - 15017 行 / 1,570,466 字符文件：打开即渲染，PSS ≈ 105 MB；
   - 长文快速滑动 fling 惯性滚动正常；调试包整会话 Janky frames ≈ 3.8%（含启动首帧），90 分位 24 ms；
   - release 构建（Rust `opt-level=3` + thin LTO）尚未单独打点，预计更好。

## 四、低错误率设计

| 手段 | 说明 |
| --- | --- |
| 单一偏移单位 | 内核、JNI、Kotlin 全部使用 **UTF-16 偏移**（与 Java/Kotlin String 一致），杜绝 CJK / emoji 的字节-字符-UTF-16 混用 bug |
| 范围严格校验 | 每个编辑 / 查询入口校验范围，错误带中文可读信息；越界 → `IllegalArgumentException` 等 Java 异常，不会静默破坏文档 |
| panic 边界 | 每个 JNI 导出函数包在 `catch_unwind` 中；Rust 侧任何 panic 都转成 Java 异常，不 abort 进程 |
| 文档注册表 | 文档以 `i64` id 存放于全局表，不向 Kotlin 暴露裸指针；过期 id 只会抛异常 |
| 词法总函数 | `lex_line` 对任意输入（未闭合注释 / 字符串 / 代理对 / 单字符等）都保证推进、不 panic、token 有序不重叠且不越过行尾 |
| 原子保存 | 写同目录临时文件 → `sync_all` → `rename`；失败回退直接写并上报错误 |
| 编码往返 | GB18030 / UTF-16LE / UTF-16BE / UTF-8 BOM 读写往返测试；保存保留原编码与 BOM |
| 精确脏状态 | 修订号标记唯一文档状态；撤销 / 重做回到保存点自动变「已保存」；保存会切断撤销合并组 |
| 测试 | `cargo test -p endmce-core`：**30 个测试全过**，含 600 步随机编辑 / 撤销 / 重做对照参考模型、编辑后增量高亮与全量重算逐行一致、跨 rope chunk 搜索、emoji/UTF-16 偏移、CRLF/GBK/UTF-16 往返、二进制拒绝、长文档 2 万行、Rusted Warfare Shell 语法规则、以及语法高亮绝对上限强制测试 |

### 语法高亮文件的绝对上限（已强制并由测试/基准证明）

为避免「恶意/极端文件把高亮器拖垮」，高亮器在代码层设置了不可突破的硬上限（`endmce-core/src/syntax.rs` 顶部常量）：

| 维度 | 绝对上限 | 超限行为 | 证明方式 |
| --- | --- | --- | --- |
| 单文件大小 | **256 MiB**（`io::MAX_FILE_BYTES`） | 打开前检查元数据，直接返回 `TooLarge`，不分配文本 | 单测创建稀疏 >256 MiB 文件断言 `TooLarge` |
| 单行长度 | **64 KiB UTF-8**（`MAX_HIGHLIGHT_LINE_UTF8_BYTES`） | `lex_line` 以 `line.len()` O(1) 拒绝，整行不高亮（纯文本） | 单测 128 KiB 行 → 0 token / 2.5 µs（release） |
| 单行 token 数 | **4096**（`MAX_TOKENS_PER_LINE`） | `Ctx::push` 丢弃后续 token，该行剩余部分按纯文本显示 | 单测 64 KiB 最密行恰好停在 4096 token |
| 高亮缓存行数 | **200 000 行**（`MAX_HIGHLIGHT_LINES`） | `Highlighter::ensure` 不再缓存更多行，后续行纯文本 | 单测 200 010 行文档 `valid_lines() == 200 000` |
| 高亮缓存 token 总数 | **2 000 000**（`MAX_HIGHLIGHT_TOKENS`） | 到达预算后停止继续缓存 | 单测密集 1000 token/行文档缓存恰好 2 000 000 token |
| 高亮缓存内存上限 | **≤ 51.1 MiB**（结构性上界） | `Token` 12 B×2M×2（Vec 容量冗余）+ `Vec<Token>`+`LexState` 28 B×200k | 例程 `highlight_limit_proof` 输出 `size_of` 推导 |

release 基准（`cargo run --release -p endmce-core --example highlight_limit_proof`，Windows x64）：

```
[1] line > 65536 bytes: 131072 bytes -> 0 tokens, 2500 ns
[2] worst-case line 65535 bytes: 4096 tokens (cap 4096), avg 1.041 ms/line
[3] token budget: 2000000 tokens cached over 2000 lines, fill 92.3 ms (6.0 MB input)
[4] line budget: 200000 lines cached (cap 200000), fill 261.5 ms
[5] cache <= 51.1 MB; document text itself <= 256.0 MB (MAX_FILE_BYTES)
```

结论：高亮器任意输入下的最坏时间/内存都有确定上界——单行 ≤ 1.05 ms、整个缓存填充 ≤ 0.27 s、缓存 ≤ 51.1 MiB、文本 ≤ 256 MiB；超过上限的部分安全降级为纯文本，不会 OOM、不会 panic。`rw_shell` 是原生 Rust 词法器（非运行时正则），不存在正则回溯爆炸。
| 实测修复记录 | 真机验证中修掉：自定义 View 在 Compose 互操作画布未裁剪导致的顶部栏覆盖、fling 速度方向取反、搜索框与编辑器输入法焦点切换（改用原生 EditText）、离开编辑器未收起输入法、从编辑页返回文件树丢滚动位置（LazyListState 提升到 AppState）、保存后文件树大小/时间不刷新（回到文件页自动重建缓存）、**代码字迹重影**（原先先画整行原色再按 cell 网格叠画彩色 token，Skia 文本 run 的字形步进与网格有亚像素偏差 → 二次叠画出现双影；改为按 token 边界分段只画一次 `drawRun`，同时减少绘制调用） |

### 文件树与全盘管理真机验证（2026-12-24，vivo V2314A / Android 15）

- 首次启动显示「所有文件访问未开启」横幅 → 点「去授权」进入系统「管理所有文件」页 → 打开开关返回，横幅消失、`内部存储` 自动展开并列出 `/storage/emulated/0` 全部目录与文件；
- 展开/收起嵌套目录（含空目录显示「（空文件夹）」、受限目录显示「无法访问此目录」）；隐藏文件、图片 / 视频 / 音频 / APK / XML 等文件类型徽标颜色正确；
- 从 `/sdcard` 打开 Python / Markdown 文件进入编辑器高亮正确；编辑并保存写回外置存储（校验文件字节变化）；重命名后文件在存储上改名且文件树与已打开标签同步更新；
- 在操作目录下「新建文件」`fresh.rs` → 自动打开编辑器 → 输入并保存到 `/sdcard/...`；长按「删除」`notes.txt` 确认后文件从存储与文件树移除；
- 从编辑页返回文件页：树滚动位置、展开状态保留，文件大小/时间已刷新。

### 动效验证（2026-12-24）

- 快速截图抓到树行按压时的白色 ripple 高亮；展开目录时子项淡入、下方节点位移动画正常；
- 浏览器 → 编辑器切换动画结束后状态完整（标签、状态栏、内容正确）；长按/菜单/对话框缩放淡入正常；
- 在 15017 行的 `long_demo.rs` 中查找 `record_14999`：计数 `1/1`，平滑滚到第 15014 行第 41 列并橙色高亮，无错位、无黑屏。

### MT 式编辑功能验证（2026-12-24 深夜）

- 长按 `mut` → 蓝色选区 + 两个圆形拖拽手柄 + 底部切换为「剪切 / 复制 / 粘贴 / 全选 / 取消」；复制 toast「已复制 4 个字符」；再长按 `value` 点「粘贴」→ 原文 `pub value: f64,` 变为 `pub name: f64,`（576 字符，单步可撤销）；
- 查找 `value` → `1/1` 橙色高亮；替换为 `amount` → 「全部替换」后第 7 行变 `pub amount: f64,`、计数归 0；点一次撤销即恢复 `pub value: f64,` 且回到「已保存」（证明全部替换是单个 undo 单元）；
- 菜单「跳转到行…」输入 20 → 光标与高亮落到第 20 行（状态栏 `行 20, 列 1`）；
- 菜单「字体大小」A+ 两次 → 编辑器字号 16.5sp 明显变大、行高同步；A− 两次恢复 14.5sp；prefs 持久化；
- `cargo test -p endmce-core`：27/27 通过（新增 replace 单步撤销 / replace_all 单步撤销并验证高亮缓存一致性）。

### 字迹重影修复与双指缩放验证（2026-12-24）

- 重影：2x 放大截图确认旧实现每个 token 字形有第二层错位描边；改为 run 分段单次绘制后同样 2x 放大截图，`use std::collections::HashMap;`、`pub struct Sample<'a> {` 等所有 token 均为单层锐利字形，无重影；
- 双指缩放：用 uiautomator 注入真实双指手势（`UiDevice.getAutomatorBridge().injectInputEvent`，见 `uiautomator-multitouch-injection` 记录的设备端注法）在编辑区捏合张开：字号从 14.5 sp 放大到约 22 sp，行高/列宽/滚动位置同步按两指中点锚定缩放；反向捏合回到 15.5 sp（toast「字号 15.5 sp」），文字恢复左对齐；字号已写入 SharedPreferences。

### 模组语法高亮 + 代码补全 + RW mods 工作区（2026-12-24 凌晨）

- 文件树新增固定根 **「Rusted Warfare mods」**，默认展开，自动定位设备上的 RW 模组目录（候选 `rustedWarfare/mods` → `rustedWarfare/units` → `Android/data/com.corrodinggames.rts/files/mods|units`；本机命中 `/storage/emulated/0/rustedWarfare/units`）；`应用工作区` 仍位于首位（该根在 pn1 之前的文件中已加入）；
- 默认装配语法文件 `.Rw_Shell.mtsx` 已打入 `assets/syntax/` 并在 Rust 内核实现 `rw_shell`（`.ini`/`.txt`/`.template` 默认启用，状态栏显示 `Rusted Warfare Shell`）：`#` 注释 / `#RRGGBB` 行尾颜色字面量 / `#!` 错误行 / `[section]` 标题 / 行首与 `;{|` 后函数名 / `function name(` 定义 / `$var` `${…}` `$(func …)` `` `func …` `` / 双引号内嵌表达式 / 三引号跨行字符串 / `if then else elif fi for while in do done case esac` 关键字 / 数字；真机打开包含全部构造的 `rw_demo.ini` 截图确认各 token 配色正确；
- 模组代码补全（数据表 1113 条）真机验证：在 `.ini` 输入 `pri` 弹出极简候选（`price 价格`、`priority 优先级`…），**默认显示在光标行下方**、不遮挡正在编辑的行；候选 5 行可视，向上拖动列表滚动、出现右侧滚动条并带惯性；点按 `buildPriority` 插入 `buildPriority: `（修正了生成器把 `key: ` 尾部空格 strip 掉的问题，现在带空格且光标落在空格后）；菜单「模组代码补全」可开关；
- 语法高亮绝对上限由 30 个 Rust 单测 + release 例程 `highlight_limit_proof` 证明（见上表）；
- **中文补全 + 行下小字注释**：真机在空行输入拼音候选「价格」→ 弹窗出现 `price 价格`、`reclaimPrice 回收价格`、`self.priceCredits() 自身资源价格` 等，点 `reclaimPrice` 后文本替换为 `reclaimPrice: `（光标在空格后）且下方自动出现小字 `回收价格`；含 `[core]`/`[attack]`/`maxAttackRange`/`isLocked: true`/`condition: $hp < 50 or $ammo >= 10`/`logic: $(if self.isMoving() and not $shielded then 1 else 0)` 的示例逐行显示注解（节：核心 / 攻击距离 / 锁定：真 / `$hp 小于 50 或者 $ammo 大于等于 10` / `$(如果 自身在移动 和 非 $shielded 则 1 否则 0)`），行高随注解条自动增加，点击/光标/滚动仍准确。

### rwmod 文件夹 / .bak 复原 / 文件冲突处理（2026-12-24）

- `core/ArchiveFs.kt`：`.rwmod`/`.zip` 虚拟文件系统（虚拟路径 `<archive>!/<entry>`）；`list/readEntry/stat/writeEntry(backup)/createEntry/deleteEntry/renameEntry`，重打包用同目录临时文件 + rename 原子替换，保存时自动把旧内容写为 `<entry>.bak` 条目；`AppState` 的 `existsPath/isDirectoryPath/listEntries/appendChildren` 支持归档展开为「RW 模组包 / 压缩包」文件夹；`openVirtualFile` 缓存副本打开文本/媒体，`flushRemoteTab` 写回压缩包并生成 `.bak`；虚拟目录支持新建/重命名/删除/属性；`EditorScreen` 修复 tempPath 标签标题被临时文件名覆盖的问题（显示原名）。
- `.bak`：`backupDirectBeforeSave`（普通文件 nativeSaveDoc 前快照）、`flushRemoteTab`（Android/data 写回前先备份、压缩包内由 ArchiveFs 备份）、`onEndmceBridgeReturn` 写回前备份；`restoreBackup` 支持普通/受限/压缩包条目，复原后关闭旧标签并刷新；`FileBrowserScreen` 单击 `.bak`（或长按「复原备份」）→ FlatConfirmDialog「复原备份」→ 写回原文件。
- 冲突：`existingTargetFor` / `copyOrMoveResolved(file,dest,isMove,overwrite,keepBoth)` / `renameConflict` / `renameFileResolved` + `ui/FileOpsDialogs.kt` 的 `FileConflictDialog`（取消 / 保留两者 / 覆盖 + 说明与目标路径）；复制/移动选择目标目录后若有同名先弹冲突框，重命名同名也弹；覆盖会先关闭目标相关标签再替换。
- 真机验证：文件树展开真实 `LineOfSight-LoS.rwmod` → 逐层进入 → 打开 `mod-info.txt`（标题显示原名）→ 编辑保存 → zip 内出现 `mod-info.txt`（改后）与 `mod-info.txt.bak`（原 2480B）→ 返回文件树单击 `.bak` 弹「复原备份」→ 复原后 zip 内 `mod-info.txt` 回到 2480B → 长按删除测试 `.bak` 条目恢复原包；普通文件 `samples/tank.ini` 编辑保存生成 `tank.ini.bak`（405B vs 改后 408B），单击 `.bak` 复原回 405B；`notes.txt` 复制到 workspace 再次复制触发「复制冲突」对话框，点「保留两者」生成 `notes (1).txt`。测试文件与 .bak 均已清理，真实 rwmod 已恢复原状。

### 设置在线更新 + endpix 图像编辑联动（2026-12-24）

- endmce 新增 `UpdateHub`（GitHub Releases 检查 tag → 解析 APK 资产 → 下载到 `files/update/endmce_update.apk` → 校验包名 → FileProvider/ACTION_VIEW 安装）与「设置」对话框（工具栏新增齿轮按钮）；启动自动检查为静默模式，任何情况都不弹窗。真机打开设置确认版本/更新区/自动检查开关显示正常；手动检查返回「检查失败：未找到发布信息」（尚未在 GitHub 发布 endmce release）。
- endpix 联动：endmce 图像查看器新增「endpix 编辑」按钮 → `AppState.launchEndpixEdit()` 把图片复制到 `/storage/emulated/0/Download/endmce_bridge/<ts>_<name>`，带 `loadPath/endmceReturn/endmceTarget/endmceOriginal/endmceName` 以 `NEW_TASK|MULTIPLE_TASK` 启动 endpix；endpix 侧新增 `ui/EndmceBridge.kt`、`MainActivity.parseEndmceBridgeIntent()/saveAndReturnToEndmce()`，在「设置 → 导出与保存」底部显示「endmce 联动 → 保存返回到 endmce」行（仅从 endmce 打开时显示）；点击后用 `nativeExportPng` 导出当前画布回 staging（png 直拷、其他后缀转对应格式），再显式 `com.endmce.app/.MainActivity` + `NEW_TASK|SINGLE_TOP|CLEAR_TOP` 携 `endmceBridgeFile/endmceBridgeOriginal` 返回；endmce `onNewIntent/onCreate` 调 `AppState.onEndmceBridgeReturn()` 写回原文件并 `mediaReload++` 刷新查看器。
- 真机验证完整往返：endmce 打开 `bridge_test.png`（1745B）→ 点「endpix 编辑」→ endpix 新窗口加载图片→导入新画布→设置→调整设置（导出与保存）看到「保存返回到 endmce」→ 点保存返回→自动回到 endmce 图片查看器并重新加载，工作区文件变为 2237B、时间更新。测试文件与 staging 已清理。endpix 改动已重新构建 release（pn608）并安装到设备（endpix 源码 `D:/tools/android-native/endpix` 同步修改：EndmceBridge.kt、AdjustSettings.kt、MainActivity.kt、AndroidManifest.xml queries）。

### 整行注解 + 宏展开 / ROOT 链接 / 右侧代码表（2026-12-24）

- 真机用含 `@global targetEffect: pop`、`@define localEffect: boom`、`price: 100`、`copyFrom: ROOT:effects/explodeEffects.template`、`spawnEffects: effect_${localEffect}`、`calc: credits=${core.price * 2 + 10}`、`dynamic: missing hp %{self.maxHp - self.hp}`、`displayText: "Demo ${localEffect}"`、`isLocked: true` 的测试文件验证：注解逐行显示 `全局变量 targetEffect = pop`、`局部变量 localEffect = boom`、`价格：100 · 设定单位造价…`、`产生效果：effect_boom · 局部变量 localEffect = boom`、`全局变量` 展开 `effect_pop`、`值引用：核心.价格 乘 2 加 10`、`动态表达式：自身最大血量 减 自身血量`、`界面显示名称："Demo boom" · 局部变量 localEffect = boom`、`锁定：真 · 禁止建造该单位`；
- `ROOT:...` 在代码行带蓝色下划线；长按弹出「跳转至相应文件 / 复制路径」，点击跳转成功打开 `effects/explodeEffects.template` 标签；
- 编辑页右边缘向左滑 → 右侧「代码表」面板（1113 条，搜索框 + 列表）滑出；测试文件已清理。

### 主界面改版 / 文件管理 / 书签 / 高权限 Android/data（2026-12-24 凌晨）

- 主界面顶部只保留路径栏：真机长按 → 提示「已复制路径」；快捷文件夹条显示 `RW mods` / `TIM 下载` / `QQ 目录`，点击 `TIM 下载` 后路径栏变为 `/storage/emulated/0/Tencent/TIMfile_recv`；
- 长按文件菜单确认包含：打开、复制到…、移动到…、重命名、分享、添加书签、属性与详细、删除；「属性与详细」对话框显示名称/路径/类型/大小/修改时间/权限/隐藏/状态（路径行点击复制）；「复制到…」选择器可上一级并复制到目标目录（真机在 workspace 根生成 `tank.ini` 副本，已清理）；「分享」成功拉起系统分享面板（tank.ini）；
- 书签：添加 `LineOfSight-LoS.rwmod`、`tank.ini`、`welcome.md` 后打开右侧书签侧栏；左滑卡片露出红色「删除」按钮并删除成功；长按拖动第一项到第二项位置，顺序由 tank→welcome 变为 welcome→tank（`input draganddrop` 验证）；测试书签已清除；
- Android/data：真机展开 `Android/data` 显示「受系统限制 · 点击授权 Root / Shizuku 访问」，点击提示安装/激活 Shizuku（或 Root）。本机无 Root/Shizuku，高权限桥的实际读写未在该机实测（代码路径：Root `su -c` / Shizuku `IShizukuService.newProcess`，编译通过，回退与提示已真机验证）。

### 编辑页文件夹侧栏（2026-12-24）

- `CodeEditorView` 监听左边缘（≤28dp）单指向右滑动（超过 touchSlop×1.4 且横向为主）→ `Listener.onEdgeSwipeRight()`，不干扰正常点按/长按选词/双指缩放（长按、双指、纵向滚动/左滑会取消边缘候选）；
- `EditorScreen` 用 `AnimatedVisibility` 滑入 `EditorFileDrawer`（`ui/EditorFileDrawer.kt`，304dp、Panel 背景、遮罩点击/关闭按钮/返回键关闭）；数据复用 `AppState.visibleNodes` 与 `refreshTree()`，打开时后台刷新并自动滚到当前文件附近；点目录调用 `state.onNodeClick` 展开/收起，点文件调用 `state.openFile` 切换/新开标签并关闭侧栏；
- 真机验证：tank.ini 编辑页左边缘右滑 → 侧栏滑出并定位到 samples 附近（tank.ini 高亮+蓝点）；点 `main.rs` → 立即切换为 main.rs 编辑、tank.ini 保留在标签栏；再次滑出点文件夹「二十五式」→ 子项 `.nomedia` 展开显示；按系统返回键 → 只关闭侧栏，仍停留在 main.rs 编辑页。

### 应用内媒体查看（2026-12-24）

- 新增 `ui/MediaScreen.kt`（`mediaKindOf` 按扩展名分流 image/audio/video），`AppState.openFile` 对媒体文件直接进入 `"media"` 屏，`AppRoot` 增加媒体路由与返回键处理，不占用文本标签页；
- 图像：PNG 打开居中显示；双击放大 2.5× 截图确认居中缩放；支持捏合/拖动/双击还原、GIF/动图（`AnimatedImageDrawable`）、超大图自动缩到 ≤4096px、API 26–27 走 `BitmapFactory` 采样兜底；
- 音频：WAV 显示时长 00:03，播放后进度推进（00:02），支持暂停/继续、拖动进度条、播完重播；
- 视频：3 秒 16:9 测试 MP4 播放时画面正常（渐变背景 + 移动圆 + 计数文字），等比居中、播放/暂停、进度条拖动、时间显示；**注意** `VideoView`（SurfaceView）在 Compose `AndroidView` 中画面黑屏（仅进度/声音），改用 `TextureView + MediaPlayer` 后正常；
- 支持格式：图像 png/jpg/jpeg/webp/gif/bmp/heic/heif/ico/tif/tiff；音频 mp3/flac/wav/m4a/ogg/aac/ape/opus/mid/midi/amr；视频 mp4/mkv/mov/avi/webm/3gp/flv/m4v/mpg/mpeg（`.ts` 归为 TypeScript 文本，不作视频）。
- **文件树缩略图**（`ui/MediaThumbnails.kt`）：图像/视频文件行左侧 32dp 圆角图标改为真实预览（图像 `BitmapFactory` 采样缩到 ≤192px；视频用 `MediaMetadataRetriever` 取首帧并叠加播放角标；加载中/失败回退 `TypeBadge`）；内存 LRU（240 张）+ 磁盘缓存 `cacheDir/thumbs`（按路径+大小/修改时间 MD5），后台 IO 解码不阻塞列表；支持普通文件、`.rwmod/.zip` 虚拟路径（`ArchiveFs.read`）与 Android/data 受限文件（`PrivilegedFs.readBytes`）；`AppState.mediaReload` 作为刷新 token，endpix 编辑写回后缩略图自动更新。
- **媒体文件信息栏**（打开后底部）：图像显示 `尺寸 W × H px`（原始尺寸，不受显示缩放影响）、大小、格式、修改时间、完整路径；视频显示分辨率、时长、大小、格式、修改、路径；音频显示时长、大小、格式、修改、路径。真机验证：photo_640x360.png → `640 × 360 px / 2.8 KB / PNG`；clip.mp4 → `1080 × 1920 px / 00:01 / 2.5 MB / MP4`；tone.wav → `00:02 / 86.2 KB / WAV`；文件树图像与视频首帧缩略图均正确显示（测试媒体已清理）。
- 顺带修复 `.ts` 扩展名冲突：此前 `mediaKindOf` 把 `.ts` 当 MPEG-TS 视频，导致 TypeScript 文件出现视频图标/角标；已从视频扩展名移除。

### 可配置底部快捷功能栏（2026-12-24，pn6）

- 新增 `ui/ShortcutBar.kt`（`ShortcutBinding` none/text/action、`ShortcutButton` id/name/short/long、`ShortcutActions` 22 项、默认 31 键 `ShortcutBarDefaults`、`displayLabel` 名称/输入兜底、`ShortcutCodec` JSON 编解码、`ShortcutKey` 32dp 扁平常驻键）与 `ui/ShortcutSettingsDialog.kt`（列表页/编辑页/恢复默认确认，m4 设计）。
- 设置页「快捷功能栏」显示「共 N 个按钮」+「编辑快捷栏…」+「恢复默认」。
- 真机（vivo V2314A / Android 15）验证：设置→快捷功能栏→编辑快捷栏显示默认 31 键与实时预览；添加按钮配置短按文本 `zz`、长按行为「换行」并保存（共 32 个）；编辑区底栏末尾出现 `zz`（无名称，默认显示按钮输入）；点击插入 `zz`（第 1 行 `zz# endmce`，光标列 3）；长按在光标处换行（第 1 行 `zz`、第 2 行 `# endmce`，26 行）；自定义名称输入 `NA` 时编辑页预览标签同步变为 `NA`；`am force-stop` 后重新启动，`zz` 键仍存在且草稿内容保留（`shortcutBar` prefs 中 `kind/text/zz` 与 `kind/action/newline` 已落盘）。默认编辑与删改逻辑、空列表提示、选区快捷条保持不变。

### pn7：媒体界面/音效转换 + QQ/TIM Android 16/17 + 文件管理底栏 + 笔尖光标/待填入 + 时间 0s

- **文件管理底栏**（m4 设计）：`ui/FileBrowserBottomBar.kt` + `FileBrowserScreen.kt`（顶栏精简为 导入文件/书签/刷新/设置，底栏固定 5 键，`LazyColumn` 改 `weight(1f)` 不遮挡列表）。真机/模拟器验证：进入 QQfile_recv 后点「上一级」→ `/storage/emulated/0/Tencent`；点「后退」→ QQfile_recv，「前进」→ Tencent；Android 16 模拟器底栏「新建文件」输入 `mod.rwmod` 创建成功且不误开查看器；真机新建 `test.any.ext` 创建成功并进入文本编辑器（任意扩展名）。
- **QQ/TIM 快捷目录（Android 16/17）**：`PrivilegedFs` 增加模式缓存/Shizuku 权限结果监听/根探测先 waitFor/Shizuku waitForTimeout 8s；`AppState` 新增 `quickFolders` 状态、`refreshQuickFoldersAsync`、`onQuickFolderClick`、`resolveQuickFolderPath`、`addAndroidDirPlaceholders`、目录历史 `goBackDir/goForwardDir/goUpDir`，`rebuildTreeAsync(scrollToPath)` 多次重试滚动到目标行。Android 16 模拟器（API 36）验证：存在 `/sdcard/Tencent/QQfile_recv`、`TIMfile_recv` 时点击 QQ 目录/TIM 下载，路径栏更新为对应目录，文件树展开并自动滚动到 QQfile_recv/qq_pub.txt、TIMfile_recv/tim_pub.txt；仅存在 `Android/data/com.tencent.mobileqq|tim/Tencent/...` 且无 Shizuku/Root 时点击显示「QQ/TIM 下载目录位于 Android/data，系统限制访问；请激活 Shizuku（或 Root）后再试」，界面不卡死。Shizuku 实际授权跳转需在装有 Shizuku 的 Android 16/17 设备上复测（本机无 Shizuku）。
- **媒体界面 / 音效转换**（m4 设计）：`ui/MediaScreen.kt` 重写 + `ui/MediaWidgets.kt` + `ui/AudioConvertDialog.kt` + `audio/AudioConvert.kt` + `AppState.convertCurrentAudio`。真机（Android 15）验证：PNG 打开显示 794×461 / 283.1KB / 图像信息卡；MP4 打开显示 742×480 / 00:04 / 1.1MB / 播放控件；`tone_wrong.mp3`（实际 WAV 2s 44.1k 立体声）打开显示「实际格式 WAV · PCM / 44100Hz · 立体声 · 00:02 · 1411kbps」与橙色扩展名不符提示；音效转换弹窗显示源信息/不符纠正提示/OGG 五档默认最强压缩 24kbps 单声道/预计 5.9KB/同目录建议名；转换成功生成 `tone_wrong (1).ogg`（9,184B），点「打开转换结果」显示 OGG · Opus / 48000Hz · 单声道 · 00:02，播放到 00:02 结束；对 OGG 转 WAV 生成 `tone_wrong (1).wav`（193,340B，RIFF/WAVE PCM16 单声道 48000Hz）。音频信息卡默认折叠，避免遮挡播放控制。未验证项：真实 MP3/FLAC/AAC 源文件转码、视频播放画面（仅打开界面/控件/时长已验证，测试时被设备上其他应用切走）。
- **笔尖光标 + 待填入**：`CodeEditorView` 选区手柄改为笔尖形；`RwFieldFill.kt` 根据当前行 `key: value` 与代码表生成允许值。真机验证：长按 `isBio` 选中出现两个蓝色笔尖手柄，助手卡片预览 `6 isBio: true` 并高亮选区、待填入行「是生物 · 布尔值」；长按 `blendOut: abc` 行显示「融出时间 · 时间（秒）」，展开列出 `0 / 0s / 0.5 / 1 / 1s`（展开时右下角代码检查面板暂时隐藏）；选择 `0s` 后行变为 `blendOut: 0s`，错误消失并提示「已填入 0s」；拖动 focus 笔尖手柄把选区从 `isBio` 扩展到 `isBio: true`（行 6 列 6 → 列 12），预览选区高亮同步更新。未验证项：锚点手柄交叉拖拽/边缘自动滚动的真机手感（逻辑已实现，仅 focus 拖动实测）。
- **时间类校验**：`RwValidator.TIME_RE` 允许数字或带 `s`/`S` 后缀的秒数。真机验证 `time_test.ini`：`buildSpeed: 0s`、`warmup: 1.5s`、`blendIn: 0` 均通过，仅 `blendOut: abc` 报 1 个 time 类型错误。

### pn9：endpix 图像编辑加载失败修复

- 根因：旧桥把暂存图写到公共 `Download/endmce_bridge` 后传文件路径给 endpix；当 endpix 未获得「所有文件访问」（Android 16/17 常见）时，endpix `openInputStream(Uri.fromFile(...))` 抛权限异常，被捕获后仅弹「加载失败: ...」。
- 修复：endmce 增加私有缓存暂存 + FileProvider `content://` URI + `ClipData`/`grantUriPermission` 读写授权 + `loadUri`/`endmceTargetUri` 额外参数（旧 `loadPath`/`endmceTarget` 仍保留，直写 Download 失败回退 MediaStore）；endpix 侧支持 `loadUri`/`endmceTargetUri`，保存返回通过内容 URI 写回。测试：真机暂时撤销 endpix 的 `MANAGE_EXTERNAL_STORAGE`（改为 default）后，从 endmce 对 `ws_test.png` 点击「endpix 编辑」→ endpix 日志 `doLoadFile ... copied=true size=289938` 成功并弹出导入对话框；导入后「调整设置 → 导出与保存 → 保存返回」成功写回工作区 `ws_test.png`（289,938B 原图→315,675B 导出图），自动返回 endmce 图片查看器并重新加载（794×461 / 308.3KB）。


### pn12：解析 RW 1.15 APK 游戏代码 + 校准代码检查报错类型

- **完整解析 APK**：`tools/rw_apk_audit.py` 直接读取 APK 内 `assets/units` / `assets/builtin_mods` 代码文件：134 个文件 / 20,238 行 / 265 个节实例（10 个 `comment_*` 节）/ 583 个唯一键 / 10,488 次键出现；19 个 `@define`（0 `@global`）、48 个 `${}` 引用、33 条 `@copyFrom*`、277 个旧式内联键；解析 `classes.dex` 字符串取得游戏解析器真实规则（float 可带 `s`/`ms`、boolean 接受 `true`/`false`/`if`、颜色走 Android `Color.parseColor`、price 以 `,`/`|` 分隔且支持 `=`/`:`、strictLevel <0/>1 报错、`..` 不允许出现在 copyFrom 等）并对照代码表 H 列注意事项。
- **代码表升级**：`tools/gen_rw_completion.py` 保留分节重复键并在第 8 列输出 `scope`；`RwCompletion` 加载 8 列并按当前节解析键类型；`allItems()` / 补全列表仍按唯一键显示（94 组重复键名）。
- **校验器校准**：`RwValidator` 重写为按节上下文查类型、旧式键解析、完整值类型/空值/comment 节/三引号/宏名/颜色名/资源设置/逻辑赋值等规则（详见上表 pn12 行）。
- **解析与测试结果**：`python tools/rw_apk_audit.py "Rusted Warfare_1.15.apk"` → Unknown sections 0 / Unknown keys 0；`python tools/rw_selftest/run.py "Rusted Warfare_1.15.apk"` → `REGRESSION cases=77 failed=0`、`OFFICIAL files=134 filesWithIssues=0 issues=0`。


### pn13：音频信息展开不遮挡音效界面（2026-12-25，m4 布局）

- 用户反馈：「音频那边的音频信息展开完全挡住音效界面了。需要重新纠正位置。」根因：旧布局用固定 `Column{ TopBar; Box(weight(1f)){AudioStage(内部 verticalScroll)}; MediaInfoCard }`，展开信息卡后底部卡片占去约一半屏高，把 AudioStage 压到 1340px 以下，`音效转换` 按钮被挤出视口（mismatch 提示/长路径时更严重）。
- m4 重做（仅 `ui/MediaScreen.kt`）：提取 `infoCard` 局部 Composable；音频走新 `AudioPage`（`BoxWithConstraints` + `Column.verticalScroll`，AudioStage 自然高度在上、MediaInfoCard 在下同一滚动流）；AudioStage 去掉 `fillMaxSize().verticalScroll()` 改 `modifier.fillMaxWidth().padding(...)` 并新增 modifier 参数；折叠态 stage `heightIn(min=viewport-45dp)` 保持摘要行贴底、展开时 min 动画到 0；展开/探测字段变化/收起时自动滚动到卡片底部/顶部。MediaWidgets.kt 与图片/视频布局不变。
- 真机验证（vivo V2314A / Android 15，pn13 release）：`audio_test.wav` 折叠态与原版位置一致（信息栏 y=2190，音频内容 y=876-1617）；展开后自动上滚约 169px，唱片顶部略出屏但标题/格式/进度条/重播/±5s/播放/音效转换按钮全部可见（y=707-1448），信息卡 8 字段+完整路径 y=1557-2212 同时完整可见；收起自动滚回顶部恢复原布局。`audio_bad.mp3`（WAV 伪装 mp3）展开后带 mismatch 警告与完整路径全部可见（y=536-2212 播放控件+信息卡+提示），无遮挡、无挤压。


### pn14：全新创意应用图标「星盘笔尖」（2026-12-25，m4 设计）

- 主人要求：「重新制作应用图标需要和endpix一样有新意」。旧图标为深灰底彩色 `</>` 矢量，较普通。m4 设计概念「星盘笔尖」：金色钢笔尖（笔尖形选区光标）+ 米金四芒星（笔尖气孔/笔缝延伸，星是笔写出来的）+ 两侧花括号 `{ }`（模块化代码）+ 暗金星盘刻度环背景；暖黑金主题统一。
- 资源：`mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}` 各 5 张 PNG（ic_launcher 48/72/96/144/192、ic_launcher_round、ic_launcher_background 108..432、ic_launcher_foreground 透明+柔和投影、ic_launcher_monochrome 纯白镂空）；`mipmap-anydpi-v26/ic_launcher.xml`/新增 `ic_launcher_round.xml` 指向 mipmap 层；AndroidManifest `roundIcon="@mipmap/ic_launcher_round"`；删除旧 drawable 矢量图标与无用的 launcher_bg color。
- 真机验证（vivo V2314A / Android 15，pn14 release）：安装后应用抽屉中图标显示正常（vivo 圆形遮罩内金色笔尖+四芒星+花括号清晰可辨，深色底与 endpix 图标风格协调）；预览图 `new_endmce_icon_preview.png` 检查 48/72/96px、浅色/深色壁纸、方形/圆形、monochrome 主题图标均正常。


### pn15：修复点击代码区偶发不展开键盘（QQ 输入法）

- 用户反馈：「为什么 qq 输入法在这里输入文字有概率无法展开键盘」；根因两条：
  1. `CodeEditorView` 抬手判定点击使用固定 `eventTime - downTime < 350ms`，而本机 `long_press_timeout=400ms`：350–400ms 的稍慢点击落在死区（不落光标也不弹键盘）；超过 400ms 则触发长按选词（不弹键盘），在 QQ 输入法场景下被感知为「有概率无法展开键盘」。修复：新增 `longPressFired` 标志，长按 runnable 实际触发时置 true；抬手 `if (!dragging && !longPressFired)` 即按点击处理，移除 350ms 死区。
  2. `handleTap()` 原先 `requestFocus()` 后同步 `showSoftInput(SHOW_IMPLICIT)`，焦点/窗口焦点切换未落地时 QQ 输入法可能忽略；改为 `showKeyboard()` 下一帧尝试 + 最多重试 3 次（焦点/窗口失焦 60ms，showSoftInput 返回 false 70ms），`onWindowFocusChanged(true)` 补发，新触摸/ACTION_CANCEL/失焦/onDetachedFromWindow 取消 pending；`docPosFromScreen` 暂不可用时也聚焦并请求键盘。
- 真机验证（vivo V2314A / Android 15，pn15 release，默认 IME 临时切到 `com.tencent.qqpinyin/.QQPYInputMethodService`）：150ms 与 360ms 点击均落光标并 `mInputShown=true`；返回隐藏后重开 5 轮无失败；点 QQ 键盘自带收起箭头隐藏（`mInputShown=false`）后再点编辑器恢复展开；450ms 长按仍选词且不弹键盘，之后点击正常展开；Home 回前台后点击正常；`input text abc` 输入期间键盘保持展开。


### pn16：紧凑化代码检查/待填入/自动填充 + 收紧代码与注释行距（2026-12-25，m4 设计）

- 用户反馈：「待填入和代码检查那边有点乱了，还有就是代码检查，待填入，自动填充的窗口大小需要更小。太大了。以及代码的行和注释需要上下紧一些。」
- m4 调整 `RwDiagnosticsPanel.kt` / `CodeEditorView.kt` / `EditorScreen.kt`：代码检查面板缩至 244×108dp 上限、待填入面板宽 ≤264dp 且选项区限高 92dp 可拖动/Fling 滚动、补全 popup 5×17.5dp 宽 56% 夹 180–236dp；待填入与代码检查互斥（待填入在屏即隐藏代码检查，消失恢复）；`baseLineHeight` 1.5→1.32×字号并加 fontMetrics 兜底、注释字号 0.68→0.65、annotationHeight 收紧，默认开注释行距约 36.6→31dp。另清理了 assist 面板内部点击保留的 350ms 时间窗，慢按 chip/待填入同样生效。
- 真机验证（vivo V2314A / Android 15，pn16 release）：rw_ui_test.ini 打开时代码检查面板紧凑显示 4 条错误、行下注释与代码紧贴不裁字；点 L3 `maxHp: abc` 行待填入折叠卡约 264dp 宽、代码检查自动淡出；展开显示提示+chip 0/1 且紧凑；L10 `stripIndex:` 展开选项区约 4 行高、拖动后显示 projectiles/projectiles2/effects3 等后段项并保留细滚动条，点击 `projectiles2` 成功填入「stripIndex: projectiles2」并提示；移回 `[core]` 行待填入消失、代码检查面板回来。空 comp.ini 输入 `pri` 弹出补全 5 行约 230dp 宽，首行 price 等完整可读，右下代码检查 1 条同时不打架。


### pn17：文件浏览器新顶栏 + 左侧抽屉 + 路径跳转 + 右上子菜单/排序（2026-12-25，m4 设计）

- 用户要求：「文件夹那边的左上角将会显示UI展开侧面栏。书签这些内容都会显示在这里包括手机内存什么的。屏幕上方的文件路径支持点击输入其他路径并跳转。右上角的UI就显示子菜单。设置刷新什么的都在那边，以及文件排序方式。当然不需要导入文件。」
- 主代理先补 `AppState` 后端：`BrowserPlace`/`browserPlaces()`（工作区/内部存储/存储卡）、`openBrowserPlace()`（未授权先引导）、`FileSortField(NAME/SIZE/TIME/TYPE)` + `fileSortField/fileSortAscending`（prefs 持久化、`@JvmName` 避开与 `private set` 的 JVM setter 冲突）、`setFileSortField/setFileSortAscending/fileSortLabel`、`entryComparator()`（文件夹优先，名称/大小/时间/扩展名类型 + 升降序，清缓存重建树）；`jumpToPath(raw): String?` 归一化绝对/相对/`..`/`~`/`file://`/`/sdcard` 别名/`zip!/entry`，归档文件转虚拟根，目录 `navigateToDir` 展开滚动、文件 `openFile`，失败返回中文错误不 toast；`activeDirTarget` 接受压缩包文件路径。
- m4 UI：`FileBrowserScreen.kt` 新 `PathHeader`（左三横线抽屉 / 中路径芯片点击跳转+长按复制 / 右竖三点菜单），删除 `BrowserToolbar`/`ToolButton`/`QuickFolderBar`/`importLauncher`；新 `BrowserSideDrawer.kt`（位置与书签抽屉：存储位置 + 快捷目录 + 书签，保留旧书签左滑删除/长按拖动/点击跳转；书签行改不透明底色 `Color(0xFF1A1611)`/拖动 `0xFF2C2317)` 修复红色删除按钮透出）；新 `BrowserPathDialog.kt`（自动聚焦+清除 ✕+错误红边+内联错误+`FlatPillButton` 禁用态）；右上 `FlatGroupMenuDialog`（刷新 / 排序方式二级页 / 设置，无导入）；`Icons.kt` 新增 `Menu/Sort/Storage/SdCard` 扁平图标；删除 `BookmarkPanel.kt`。
- 真机验证（vivo V2314A / Android 15，pn17 release）：顶栏三按钮+S 路径芯片/无工具栏无导入；点路径弹窗输入 `/sdcard/Download/does_not_exist_pn17` 显示红色内联错误且弹窗保持，输入 `/sdcard/Download/pn17_test` 规范化到 `/storage/emulated/0/Download/pn17_test` 并展开滚动定位；`../../Download/pn17_test` 相对跳转与 `refresh_test.txt` 文件跳转打开编辑器成功；长按路径 toast「已复制路径」。右上菜单含刷新/排序方式/设置，排序子菜单四字段+升/降序当前打勾；大小升序 5B/10B/60B/120B/300B、大小降序反向、修改时间升序按日期、类型升序 bin/ini/log/txt、重启后排序与书签顺序/内容持久化。左侧抽屉显示存储位置（应用工作区/内部存储）、快捷目录（RW mods/TIM 下载/QQ 目录）、书签空态；点内部存储/应用工作区/RW mods 正确导航并高亮当前目录；添加书签、左滑删除、长按拖动换序、点击书签跳转目录、返回/✕/遮罩关闭均正常；书签行透红问题修复后复验干净；测试文件与测试书签已清理，排序恢复默认「名称 · 升序」。

### pn18：文件浏览器「详细」+ 列表显示选项 + 创建时间/文件夹大小（2026-12-25，m4 设计）

- 用户要求：「文件夹右上角将会额外显示详细。包括文件夹/文件创建时间。大小。等等可选择显示选项。」
- 后端 `AppState.kt`：新增 `FileDetailOption(大小/创建时间/修改时间/类型/项数)`、`RowDetailOptions`（默认 size=true/created=true/modified=false/type=false/count=true）、`rowDetailOptions`/`setRowDetailOption`/`resetRowDetailOptions`（prefs 持久化）；`FsEntry.created` + `populateCreatedTimes()`（共享存储批量 MediaStore `DATE_ADDED` 查询，`Os.lstat` ctime 兜底）；`buildRowMeta()` 按选项生成行右侧 meta（含 `建/改 MM-dd HH:mm`，展开目录前预热子缓存）；`FileDetails.created`、`DirectoryStats(totalBytes/fileCount/dirCount/complete)`、`DetailedInfo(details, stats, directoryLike)`、`suspend loadDetails(file)` / `loadActiveDirDetails()`（IO 线程异步，8 秒/20 万项/深度 64 上限，可取消，超限 `complete=false`）、`activeDirTitle()`；`activeDirTarget` 兼容压缩包容器。真机 statx 探针确认设备 FUSE/`/data` 无 birth time（`STATX_BTIME` 未置位），Java NIO creationTime 也等于 mtime，因此创建时间采用 MediaStore DATE_ADDED 优先 + ctime 兜底（例如 `pn18_test/big.log` mtime touch 成 2023-02-03 04:05，属性显示创建 2026-12-25 02:00:40 / 修改 2023-02-03 04:05:00，可明确区分）。
- m4 UI：新增 `BrowserDetailsDialog.kt`（「详细」弹窗：头部/当前路径、详情区 230dp 可滚动、加载呼吸占位、失败态、路径点击/长按复制、两列 `DetailOptionTile` 选项 + 恢复默认 + 关闭）；`FileBrowserScreen` 右上菜单第一组增加「详细」（`IconKind.Info`），`showDetails` 接线，`TreeRow` meta weight 0.6→0.95；`FileOpsDialogs.kt` 的 `FilePropertiesDialog` 改 `produceState { loadDetails(file) }` 异步并展示创建时间/递归大小/项目数，抽出 `DetailsState`/`DetailsLoading`/`PropRow`/`formatDetailSize`/`formatDetailTime` 共用；修正 `Root/Shizuku` 文案拼写。
- 真机验证（vivo V2314A / Android 15，pn18 release）：右上菜单显示 刷新/详细/排序方式/设置；打开 pn18_test（notes.txt 100B / big.log 4000B / alpha_dir/inner.ini 256B）详细：创建 2026-12-25 01:59:19、修改同、大小 4.3 KB（4356 字节）、项目 3 个文件 · 1 个文件夹、权限/隐藏全部可见；长按文件夹属性与 big.log 属性均显示创建/修改/递归或文件大小；列表默认行显示 `文件夹 · 3 项 · 建 12-25 02:00`、`3.9 KB · 建 12-25 02:00` 等（时间完整不截断）；切换 修改时间/类型/创建时间 选项立即更新弹窗选中态与背后列表（如 `LOG · 3.9 KB · 改 02-03 04:…`，多字段同时开启时末尾省略），重启后非默认选项持久化；「恢复默认」恢复 大小/创建时间/项数 并刷新列表；内部存储详细异步统计返回 `≥ 10.90 GB（11703298037 字节）`、`12049 个文件 · 992 个文件夹` 并标注「统计未完成」；测试文件夹 `Download/pn18_test` 已清理，选项恢复默认，应用留在首页。

### pn19：文件管理器专属精致星盘背景（2026-12-25，m4 设计）

- 用户反馈：之前给的参考图是给**文件管理器做背景**的，不是把文件管理器整体 UI 换掉；旧背景没把中轴放在对应中间，而且效果太敷衍。本轮只重做背景（m4 实现），文件管理器布局/控件一行未动，编辑器/媒体页保持原样。
- `ui/FileManagerBackground.kt`（新）：`FileManagerAstrolabeBackground` 画布比例/圆心严格 `width/2, height/2`（文件管理器可视区域正中），`R=min(w,h)*0.48`；外圈双线+360°四级刻度+2°刻度带+细点环+十二宫分隔/罗马数字、Rete 环+弧形指针、偏心黄道环/equant/虚线行星轨/照准仪、完整 12 星座折线+三级星等+星芒+衬线标签、16 芒分面中心罗盘+点阵射线、三层星野+微光+暗角+慢速流星；缓存图层仅旋转/闪烁重绘，~30/15fps，不拦触摸。
- `FileBrowserScreen` 根 Box 最底层绘制新背景，Column 遮罩 55%→20%（`0x33070605`）；`AppRoot` 在 `state.screen == "browser"` 时跳过旧 `AstrolabeBackground` 避免两层叠加（编辑器/媒体页仍保留旧背景）。
- 真机验证（vivo V2314A / Android 15，pn19 release）：主界面星盘圆心居中（罗盘星在屏幕中轴），外圈刻度/星座标签（Pisces/Aries/Taurus/Gemini/Cancer/Leo/Virgo/Libra/Scorpio/Sagittarius 等）/中心罗盘清晰可见，背景细节明显精致；文件管理器顶栏/抽屉/列表/底栏布局与 pn18 完全一致，文件名与右侧 meta 清晰可读。

### pn20：快捷目录 QQ/TIM 跳转修复（2026-12-25）

- 用户反馈：左侧抽屉快捷目录的 QQ 下载和 TIM 文件夹跳转无效。
- 根因：本机存储 FUSE 大小写不敏感，实际目录是 `/storage/emulated/0/tencent/TIMfile_recv`（小写 `tencent`），但快捷目录候选用 `Tencent`；`File.exists()` 成功而路径大小写与文件树真实节点路径不一致，导致展开祖先/滚动定位/当前行高亮全部找不到目标；QQ 候选还会优先命中 `tencent/MobileQQ` 数据目录而非下载目录。
- 修复（`AppState.kt`）：新增 `resolvePathCaseInsensitive()`（按真实目录项逐级匹配，缓存 parent 列表，高权限目录走 `PrivilegedFs.list`）；`computeQuickFolders`/`resolveQuickFolderPath` 返回真实大小写路径；`QQ 目录` 改名 `QQ 下载`（`QUICK_LABEL_QQ`），移除 `Tencent/MobileQQ` 与 `Tencent/TIM` 通用数据目录兜底，QQ 候选优先 `QQfile_recv` → `MobileQQ/QQfile_recv` → `Android/media/...` → `Download/QQ`，TIM 增补 `Tim/TIMfile_recv` 并保留特权路径候选；`rebuildTreeAsync` 滚动匹配加入忽略大小写兜底，重试 30×40ms。
- 真机验证（vivo V2314A / Android 15，pn20 release）：抽屉显示 TIM 下载 `/storage/emulated/0/tencent/TIMfile_recv`、QQ 下载 `/storage/emulated/0/Download/QQ`；点 TIM 自动展开 `tencent/TIMfile_recv`、滚动到顶部 4 个文件并高亮「目标」；点 QQ 定位并展开 `/Download/QQ`（空文件夹）且高亮；RW mods 回归正常。

### pn21：右侧代码表分类展开 + 双指缩放至最长行 + 标签长按信息（2026-12-25，m4 设计）

- 用户反馈：代码模式右侧代码栏必须按分类节和代码展开；双指缩放必须最大缩小到最长代码行；标签栏允许长按显示其他内容，标签栏本身保持固定。
- 后端 `RwCompletion.kt`：新增 `RwCatalogGroup` 与 `catalogGroups()`（懒加载缓存）：21 个合并 section 分类 + 3 个通用分类（逻辑表达式/特殊值/通用键），共 1212 项；`tools/rw_selftest/RwRegression.kt` 增加目录断言并全过（`CATALOG groups=24 items=1212`、77 回归案例 0 失败）。
- 双指缩放 `CodeEditorView.kt`：`fitLongestLineFont()` 取 `(width-gutter-pad*2)/(longestLineCells*pxPerSp)` 夹在 4–10sp 作为 pinch 最小值；`ACTION_POINTER_DOWN` 计算 `pinchMinFont`，MOVE 用 `coerceIn(pinchMinFont, 28f)` 并 `scrollPxX.coerceIn(0f, maxScrollX())`；10sp 以下注释字号按 `min(8.5, sp*0.85)` 同步缩小；`AppState.updateEditorFontSize` 范围 4–28sp、按 0.1sp 取整，菜单字号 `%.1f sp`，FontSizeDialog A− 下限 4 sp。
- m4 UI：`CodeTablePanel.kt` 重写为扁平化 LazyColumn 分类头（展开箭头/标题/中文/条数/hint）+ 展开代码行；搜索标题命中保留整组、否则仅命中行，命中的组自动展开，查询变化重置展开态，清空回全收起；默认计数 `24 分类 · 1212 条`（修正了 m4 初版用 `allItems().size=1113` 的不一致）。新建 `TabInfoDialog.kt`（FlatDialog 16dp strong）：路径/语言/状态/行数/字符数/大小/修改时间 + 复制路径/切换到此/关闭标签；`EditorScreen.kt` 标签 `combinedClickable` 长按弹窗、`closeRequestIndex` 支持关闭任意标签（脏标签确认）、标签栏位置/40dp 固定布局不变、FontSizeDialog 下限 4。
- 真机验证（vivo V2314A / Android 15，pn21 release）：右侧代码表打开显示 24 分类 · 1212 条，全收起；展开 `[core]` 显示 181 键（code/trans/type/desc 清晰），搜索 `turret` 显示 105 条并按 core/graphics 等命中组自动展开；长行测试文件（145 字符 `TAIL_END_MARKER`）双指捏合缩小后自动停在约 5.1sp，最长行及末尾 `TAIL_END_MARKER` 完整显示（注释同步缩小）；标签栏固定在顶，长按当前/非当前标签均弹出信息面板（语言/路径/25 行/666 字符/1.3 KB/修改时间等），切换到此与关闭标签正常（关闭后剩余 welcome.md）；字体恢复至约 14.1sp；测试文件 `pn21_longline.ini` 与 pinchtest.jar 已清理。

### pn22：单位类型待填入分组（原版/当前模组）+ 基础单位模板校验与快捷填充（2026-12-25，m4 设计）

- 用户需求：待填入在单位类型字段额外展开单位类型（原版单位 / 模组单位 / 索引当前模组文件夹的全部单位，以 mod 内单个模组文件夹为单位）；提供最基础的单位代码模板作为游戏最基本单位输入；`.ini` 内缺失最基础项时显示错误，并在错误中启用快捷填充；模组文件夹内的 `.txt` 等非 ini 模板只管单位代码语法错误，不管整体完整性。
- 后端实现：新增 `ui/RwUnitCatalog.kt`（`ensureLoaded` 加载 `assets/rw_units.tsv` 的 121 个原版单位；`findModRoot` 通过 `mod-info.txt` 祖先或 `units`/`mods` 子目录定位当前模组；`modUnits` 递归扫描 `.ini` 的 `[core] name`，跳过 `dont_load`/隐藏/`.bak`/超大文件，上限 2000 文件/深度 8，按根目录 mtime 缓存并在 `AppState.saveTab/saveAll` 与快捷填充后 `invalidateModCache()`）；`ui/RwUnitTemplate.kt`（`TEMPLATE` 与用户提供的 `单位通用模板.txt` 一致，`isModIni` 仅认模组/游戏目录下的 `.ini`，`analyze()` 解析 `copyFrom` 多父级继承与覆盖，按模板校验必需键/节及非 NONE 移动类型需 `moveSpeed`，`fillMissing()` 生成补全文本）；`ui/RwValidator.kt` `RwIssue` 增加 `fix: String?`，校验末尾追加 `RwUnitTemplate.validateBasics`；`ui/RwFieldFill.kt` 单位类型分支通过 `RwUnitCatalog.unitGroups(documentPath)` 生成「原版单位 / 模组单位 / 特殊」分组选项；`EditorScreen.kt` 把 `tab.path` 传入 `CodeEditorView.setDocumentPath`，并为诊断面板提供 `applyIssueFix`（`nativeGetText` → `fillMissing` → `nativeReplace` + 光标、刷新校验、Toast）；`AppState.kt` 启动加载单位目录与保存后失效缓存；资源新增 `assets/rw_units.tsv` 与 `assets/rw_unit_template.txt`。
- m4 UI：`CodeEditorView.kt` 待填入面板按 `RwFillOption.group` 绘制 18dp 可折叠分组头（`▾ 原版单位 121` 等，默认全展开，点标题折叠/展开、仅可见组参与布局/命中/滚动，切换字段或文档后重置；非分组字段保持原样），修复了逐帧重复测量与 Rect 分配（布局缓存 + Rect 复用）；`RwDiagnosticsPanel.kt` 为 `issue.fix != null` 的条目追加金色「＋ 填充」芯片，行点击跳转与芯片回调为并列兄弟节点不会双触发，面板尺寸与动画保持不变。
- 验证：`python tools/rw_selftest/run.py` → `CATALOG groups=24 items=1212`、`UNIT_TEMPLATE checks=6 ok`、`UNIT_FILL checks=5 ok`、`REGRESSION cases=77 failed=0`；带 RW 1.15 APK → `OFFICIAL files=134 filesWithIssues=0 issues=0`。真机（vivo V2314A / Android 15，pn22 release）自建 `/sdcard/rustedWarfare/mods/pn22_test`：`partial.ini`（仅 `[core] name`）打开显示「代码检查 4」及四条基础缺失错误、每条带「填充」；点填充后补全 price/maxHp/mass/radius、`[graphics] image: SHARED:blank.png`、`[attack]` 四布尔、`[movement] movementType: NONE`（19 行 246 字符），诊断清零；`moving.ini`（`movementType: LAND`）只报 `moveSpeed` 缺失，点填充补入 `moveSpeed: 1` 后清零；`child.ini`（`copyFrom: base.ini`）不误报；`template.txt`（同 partial 内容）无完整性错误；`actions.ini` 点 `spawnUnits` 待填入显示「产生单位 · 单位类型」、分组头「原版单位 121」/「模组单位 4」（pn22Action/pn22Child/pn22Moving/pn22Partial，base.ini dont_load 已跳过），折叠原版组正常，点 pn22Child 填入 `spawnUnits: pn22Child` 并提示「已填入 pn22Child」。测试标签已关闭、测试目录已删除，应用回到仅 welcome.md 的干净状态。

### pn23：ROOT/CORE/SHARED/相对路径待填入跳转 + ROOT 下划线/光标间距修正（2026-12-25，m4 设计）

- 用户需求：对于 `ROOT:` 这类文件路径，待填入那边如果能在路径中到达对应文件则显示跳转；另外路径底部的下划线把光标隔开一段距离，空出一段位置没法精确输入文字。
- 后端实现：新增 `ui/RwPathResolver.kt`（`parseRaw` 忽略 NONE/IGNORE、支持 ROOT/CORE/SHARED 前缀；`candidates/resolve` 按游戏语义生成候选：ROOT→当前模组根目录（`RwUnitCatalog.findModRoot`，含回退祖先目录），CORE→祖先目录下的 `units/`，SHARED→祖先目录下的 `units/shared/`，相对路径→当前文件目录，绝对路径直用；rwmod/zip 虚拟路径 `archive!/entry` 支持 mod-info 根定位、相对路径与 `..` 归一化；由调用方提供 `exists` 复用 ArchiveFs/PrivilegedFs 检测）；`AppState.resolveCodePath` 以 `existsPath` 驱动并让 `resolveRootLink` 复用之；`RwFieldFill.jumpCandidate(line, cursorCol, info)` 优先取光标所在/行内 `ROOT:` 链接，其次 `file`/`file(s)` 字段当前值（逗号分隔取光标所在 token，否则首个）；`EditorScreen` 监听 `onPathJump` 打开文件/选中目录，root 长按菜单的跳转也改用 `resolveCodePath`。
- m4 UI：`CodeEditorView.kt` 新增 `Listener.onPathJump`、`setPathJumpResolver` 与 `AssistData.jumpTarget`；按（documentPath, candidate）缓存解析结果并仅在文档/候选变化或保存刷新后重查；待填入面板在标题与折叠箭头之间绘制金色「跳转 →」小芯片（折叠/展开状态均显示；无跳转时 layout 与旧版像素一致；命中区为整行高 22dp、至少 44dp 宽；按压有反馈，拖动取消；触摸模式 6 优先于折叠/选项命中且不参与选项滚动）；ROOT 下划线改为 `baseline + max(1.5px, textSizePx*0.08)`、线宽随字号（`max(1.2px, textSizePx*0.07)`），光标改按字体 metrics 基线上下界对齐（`baseline+ascent-1dp` ~ `baseline+descent+1dp`，钳制在代码行内）。
- 验证：JVM 回归 `PATH_JUMP checks=12 ok`（ROOT 模组根、相对当前目录、缺失目标、NONE、CORE/SHARED 祖先游戏根、rwmod 虚拟根/相对/父级、ROOT 字段候选、file(s) 光标 token、非路径字段无候选），`REGRESSION cases=77 failed=0`，官方 APK `OFFICIAL files=134 filesWithIssues=0 issues=0`。真机（vivo V2314A / Android 15，pn23 release）`/sdcard/rustedWarfare/mods/pn23_test`：`test.ini`（`image: ROOT:shared/x.png`，目标存在）待填入面板显示「跳转 →」芯片，点击打开 x.png 图像查看器（32×32 PNG）；`missing.ini`（`ROOT:shared/missing.png` 不存在）不显示跳转芯片；`rel.ini`（`image: rel.png`，目标在 units 目录）显示跳转芯片并点击打开 rel.png；ROOT 下划线紧贴路径底部、光标高度贴合文字框、原空档消失，长按 ROOT 链接菜单保留。测试标签已关闭、`pn23_test` 及临时构建文件已删除，应用回到仅 welcome.md 干净状态。

### pn24：全新黑底白 logo 应用图标（2026-12-25，m4 设计）

- 用户需求：图标换成和 endpix 差不多的软件图标，背景黑色、logo 白色；重新设计。
- 设计（m4）：沿用 endpix 图标的蓝图网格 + 圆角方形/圆形轮廓 + 粗圆头白色扁平笔画家族，但改为 endmce 的代码编辑主题：背景 `#060606` 近纯黑、网格 `#202020`；纯白 `#FFFFFF` 的 `</>` + 斜杠 + 底部虚线代码行 + 方块光标，无渐变/阴影/文字。网格几何与 endpix 对齐（legacy 8×8、首线 2/192、步距 26.857/192；adaptive 40k−4 px@432/10dp 步距），round 为完整圆形；foreground/monochrome 只有白色+alpha（monochrome 与 foreground 字节一致），自适应安全区 bbox 半对角 126px < 144px 安全半径。
- 产物：替换 `app/src/main/res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/` 下 `ic_launcher.png / ic_launcher_round.png / ic_launcher_background.png / ic_launcher_foreground.png / ic_launcher_monochrome.png` 共 25 个 PNG（尺寸与 endpix 完全一致：legacy/round 48/72/96/144/192，adaptive 108/162/216/324/432）；`mipmap-anydpi-v26/ic_launcher*.xml` 未改。8× 超采样 + LANCZOS 输出。
- 真机验证（vivo V2314A / Android 15，pn24 release）：安装后桌面第二页显示新 endmce 图标——黑色圆角方形网格底、白色 `</>`/虚线/光标清晰，与同页 endpix 蓝色图纸网格图标同族且区分明确；应用启动正常。

### pn25：内存定义 + 选区浮条 + 快捷键入口迁到编辑器右上角 + 灰白主题回退（2026-12-25，m4 设计）

- 用户需求：`@memory` 属于内存定义，按格式处理；选中文字时除「翻译」外的操作搬到光标上方；快捷键设置放在 ini 编辑界面右上角设置里而不是文件夹设置；金色风格换回灰白风格，除背景界面。
- 内存定义（主代理）：新增 `ui/RwMemory.kt`（允许类型 12 种、保留字/非法字符校验、`@memory` 行解析支持 `:`/`=`、`defineUnitMemory` 列表校验）；`RwValidator` 增加 `@memory` 分支（必须在 `[core]`、格式/名字/类型/逗号单变量校验、同文件重复类型冲突检测）与 `memories` 值格式校验；`RwFieldFill` 识别 `@memory` 行为「内存定义/内存类型」并给 12 种类型芯片，`defineUnitMemory`/`updateUnitMemory`/`setUnitMemory`/数组内存字段提供格式提示与模板芯片；`RwAnnotations` 为 `@memory` 行生成「内存定义 name：类型」注解。JVM 回归新增 `MEMORY_DEF checks=18 ok`，官方 APK 134 文件仍 0 问题。
- m4 UI：
  - `CodeEditorView` 新增选区上方浮条（Canvas + 命中）：按钮 剪切/复制/粘贴/全选/取消；位置优先选区上方，避让待填入面板/手柄；拖手柄和双指缩放时隐藏、松手恢复；操作直接调用 `cutSelection/copySelection/paste/selectAll/clearSelectionPublic`。`EditorScreen` 选区底栏仅保留「翻译」；选中时隐藏待填入面板（主代理微调 `assistVisible`），使浮条紧贴选区。
  - `SettingsDialog` 删除快捷功能栏区块（文件夹设置只剩版本/软件更新）；`EditorScreen` 右上角 ⋮ 菜单新增「快捷功能栏…」打开 `ShortcutSettingsDialog`，空快捷栏提示直接打开它。
  - `Theme.kt` 恢复 pn11 前 ZCode zai-dark 中性灰白调色板（`#161616/#202020/#2B2B2B`、白 alpha 线/悬停、`#E5E5E5/#ADADAD/#747474` 文字、ZCode 蓝 `#4099FF` 强调色、原语法 token 色），`FileTypes.kt` 恢复原文件类型配色，`CodeEditorView` 查找高亮恢复原值，`BrowserSideDrawer` 书签行改中性灰；`AstrolabeTheme.kt` 与 `FileManagerBackground.kt` 一行未动，金色星盘背景保留。
- 真机验证（vivo V2314A / Android 15，pn25 release）：文件浏览/编辑器/菜单为灰白深色 UI（蓝强调色 + 彩色语法），星盘背景保持金色；`mem.txt` 中 `@memory ready: boolean` 注解「内存定义 ready: 布尔 (boolean)」，`@memory ammo:` 报缺少类型且待填入显示「内存定义 · 内存类型」并可点 `float` 芯片填入修复，`@memory bad: nope` 红字报未知内存类型，`defineUnitMemory` 正常注解；长按选中 `float` 后选区上方出现「剪切/复制/粘贴/全选/取消」浮条、底部只留「翻译」，点取消清除选区；编辑器右上角菜单显示「快捷功能栏…」并能打开快捷栏设置；测试标签未保存放弃、`pn25_test` 已删除，应用回到仅 welcome.md。

### pn26：图片查看器轻量单图层图片编辑器 + 编辑模式菜单（2026-12-25，m4 设计）

- 用户需求：查看图片那边配置轻量图片编辑器，只编辑单个图层，采用 endpix 方案；不要小地图，只要缩放/移动/调色板和一些工具；右上角编辑模式展开为「轻量编辑」「endpix 编辑」，没装 endpix 时只显示轻量编辑。
- 后端（主代理，`AppState.kt`）：`isEndpixInstalled()` 检测 `com.endpix.nativeapp`；`openLightImageEditor()` 校验 PNG/JPG/JPEG/WebP 并切 `screen="imageEdit"`；`encodeEditedImage(bitmap)` 工作线程编码（PNG 无损 / JPEG q95 白底 / WebP API30+ 无损）；`saveEditedImageBytes(bytes)` 写回原文件或压缩包条目并生成 `.bak`、同步特权缓存副本、`mediaReload++`、toast；`AppRoot.kt` 新增 `imageEdit` 路由与过渡、该屏跳过星盘背景且 root BackHandler 不接管。
- m4 UI：`MediaScreen.kt` 新增 `ImageEditAction`/`EditModeItem`：装了 endpix 显示「编辑 ▾」下拉（轻量编辑 / endpix 编辑），未装只显示「轻量编辑」按钮；新 `LightImageEditorScreen.kt`（约 1580 行）：顶栏返回/文件名/尺寸与未保存状态/撤销/重做/保存；`PixelCanvasView` 单图层 ARGB_8888 位图、透明棋盘格、最近邻渲染、双指缩放+双指平移/移动工具单指平移/双击 2.5x；左侧移动/画笔/橡皮/油漆桶/取色器；右侧 endpix `EP_SIDE_EXT32` 色板与 `EP_SIDE_EXT60`+HEX 调色板弹窗；底栏尺寸 1–32 与缩放步进；撤销/重做采用脏矩形像素补丁（≤20 条且≤64MB）；保存异步编码并禁用交互，脏返回弹「放弃修改？」确认回查看器；超 8192px/4000 万像素/堆水位阈值拒绝解码防 OOM。
- 真机验证（vivo V2314A / Android 15，pn26 release）：`pn26_test/test.png`（64×64 四色+透明洞）：图片查看器右上角「编辑 ▾」→ 菜单「轻量编辑 / endpix 编辑」→ 轻量编辑打开单图层编辑器；顶栏返回/文件名/64×64·已保存/撤销/重做/保存可见可点；右侧选红色、底栏选 8 号笔在绿色区绘出锐利像素红色笔画，未保存变橙色、撤销可用；撤销后笔画消失；油漆桶点击绿色区整片填成红色；取色器点黄色自动回画笔并在蓝色区绘出黄色笔画；调色板弹窗显示 60 色与 #FFFF00 HEX 输入；保存后 toast「已保存 test.png」，设备 `test.png` 223B→334B 且生成 `test.png.bak`（原 223B）；返回弹「放弃修改？」确认后回到查看器显示已保存版本（黑斜线保留）；缩放 + 到 150% 出现「适应窗口」按钮并恢复 100%。测试目录/临时文件已清理。
- 坑：Compose AndroidView interop 不裁剪子 View（`DrawChildContainer`/`AndroidViewsHandler` clipChildren=false），`PixelCanvasView.onDraw` 的 `drawColor(STAGE_COLOR)` 会铺满整窗覆盖同一帧先画的顶栏；已在 onDraw 首部 `clipRect(0,0,width,height)` 并对 AndroidView 加 `clipToBounds()`，顶栏正常显示。

### pn27：文件管理器右上角更新绿点（2026-12-25，m4 设计）

- 用户需求：如果有更新，文件夹右上角设置会显示绿色点表示存在更新。
- 实现（`FileBrowserScreen.kt` PathHeader）：右上角「更多操作」按钮外包 `Box(contentAlignment = TopEnd)`（仍为 44dp，顶栏布局零位移），读取 `UpdateHub.hasUpdate` Compose 状态；为 true 时显示 `UpdateDot`（9dp 绿圆 `Palette.Success` + 1dp `Palette.Panel` 描边、6dp 内缩，`fadeIn(180)+scaleIn(220)` 出现，`fadeOut(140)+scaleOut(140)` 消失）；为 false 不发射节点；contentDescription 在更新时变为「更多操作（有可用更新）」。无更新时不占位、不弹窗。
- 验证：构建 pn27 release；用同一份 pn27 源码临时把 versionCode/versionName 改为 26/pn26 打测试包安装（模拟旧版本），启动后静默检查发现 GitHub 最新 pn27，右上角按钮右上出现绿色小圆点；随后覆盖安装正式 pn27（versionCode 27），重启后为最新版，绿点消失且顶栏布局不变。

### pn28：从文本编辑器跳转到图片/媒体后返回原编辑页（2026-12-25）

- 用户需求：编辑文本文件时跳转的图片，跳转后能直接返回之前的文本文件编辑页，而不是返回文件夹。
- 实现：`AppState` 新增 `mediaReturnScreen`（默认 `browser`）；`captureMediaReturnTarget()` 在 `openFile` 与 `openVirtualFile` 的媒体分支前调用：当前屏为 `editor` → 记录 `editor`；`media`/`imageEdit` 内部保持原来源；其余（browser）→ `browser`。新增 `leaveMedia()`：`mediaReturnScreen == "editor"` 且 `tabs` 非空时把 `screen` 切回 `editor`（原 activeTab/文档/光标保留），否则回 `browser`。`MediaScreen` 顶栏返回按钮、路径为空兜底、`AppRoot` 系统返回键全部改调 `leaveMedia()`；轻量图片编辑器关闭仍回 `media`，endpix 桥接返回仍为 `media`，随后返回继续走 `leaveMedia()`。
- 真机验证（vivo V2314A / Android 15，pn28 release）：`pn28_test/units/test.ini`（`image: ROOT:shared/x.png`）编辑器点「跳转 →」打开图片查看器；点查看器左上返回箭头回到 test.ini 编辑页（welcome.md/test.ini 标签与行 8、列 16 光标状态保留），不再回文件夹；再打开图片后按系统返回键同样回到 test.ini。测试标签/目录/临时文件已清理，应用回到仅 welcome.md 干净状态。

### pn29：星盘背景重做 + 路径条原地编辑 + 下划线/缩略图 + 像素编辑器对齐 endpix + 查看器背景（2026-12-25）

- 用户需求：① 背景主题重做：移除文字、圆心在屏幕左边、外缘在右边、修正圈歪；② 文件夹顶栏路径跳转不要弹窗，直接在上面写；③ INI 文件路径下划线多出空白，需贴合文字最左右；④ .bak 复原图片后缩略图不直接更新；⑤ 轻量像素编辑器要和 endpix 差不多：子菜单、HSV 调色板、棋盘格/网格线设置、高性能、大小调整、框选齐备，界面与 endpix 一致；⑥ 观看图片界面允许切换背景色（灰/白/棋盘格）。
- 实现：
  - 背景（m4）：`FileManagerBackground.kt`、`AstrolabeTheme.kt` 重做；无文字、全部同心、圆心 `(0.085w,0.48h)`、半径 `0.885w`（外缘 0.97w）；所有旋转层绕 axis 旋转；删除偏心黄道/equant 圆；星座有界慢摆。主代理审查发现并修正「side 误当 radius」导致外缘只到屏幕中部 0.44w 的问题（`side = 2 * radiusPx`）。
  - 路径条（m4）：`FileBrowserScreen.PathHeader` 原地 `BasicTextField` 编辑 + 内联错误条；删除 `BrowserPathDialog.kt`。
  - 下划线（主代理）：`CodeEditorView.rootLinkInkSpan()` 按实际 token runs/画笔测量墨迹左右边界绘制下划线。
  - 缩略图（主代理）：`MediaThumbnails.invalidate()` + path-hash 前缀磁盘缓存 + refreshToken 入缓存键；`restoreBackup()`/`saveEditedImageBytes()` 主动失效并刷新树。
  - 像素编辑器（m4）：重写 `LightImageEditorScreen.kt`，新增 `LightPixelCanvasView.kt`/`LightEditorWidgets.kt`/`LightHsvDialog.kt`/`LightResizeDialog.kt`；6 工具+子菜单、HSV 方块/色环、32 色调色板+取色器、调整大小、方框选区/复制剪切粘贴删除/裁剪到选区/拖动移动、网格/棋盘格开关、瓦片补丁撤销与高性能绘制。主代理修复 `AndroidView update` 不触发重绘导致网格/棋盘格开关不即时生效的问题（显式 `v.invalidate()`）。
  - 查看器背景（m4）：`MediaScreen` 图片查看器三档背景切换（灰/白/棋盘格）。
- 真机验证（vivo V2314A / Android 15，pn29 release）：
  - 文件管理器背景：圆心位于屏幕左侧（罗盘星完整可见）、外圈刻度环扫到屏幕右边、全同心无文字；间隔 2s 两帧像素差确认动画运行；编辑器共享背景同样无文字/圆心靠左。
  - 路径条：点顶栏路径条直接原地输入（无弹窗、键盘自动弹出）；清空输入 `/nope` 回车在顶栏下方显示红字「路径不存在…」且输入框红色描边；输入合法目录回车/✓ 退出编辑并跳转成功。
  - 下划线：`test.ini` 第 2 行 `image: ROOT:shared/x.png` 下划线像素 x=221..558，与字形墨迹 222..556 贴合（修改前为 218..559，两端各多出约 4px 空白）。
  - 缩略图：`pic.png` 为蓝色图（299B）并带 `pic.png.bak`（红色图 295B）；长按 .bak → 复原备份 → 确认后文件恢复为红色图，列表缩略图立即由蓝变红；`edit.png` 编辑器保存后 349B→428B 并生成 349B `.bak`。
  - 像素编辑器：64×64 透明 PNG 进入轻量编辑：界面与 endpix 同款（左 6 工具、右 32 色、底栏移动/缩放/撤销重做）；画笔子菜单显示 10/60px、像素/透明滑条、完美线条/叠色；点选中黑色块弹出「取色器/HSV」，HSV 方块模式调 H=103°/S=94%/V=92% 得到 `#4CEC0F` 确认后在黄色块绘出绿色笔画；HSV 色环模式显示色相环+内 SV 方块与标记；更多工具菜单含重回中心/调整大小/翻转/网格/棋盘格/灰度，关闭棋盘格与网格立即重绘；调整大小 +3px 应用后尺寸 67×64、内容按锚点居中、撤销栈清空；框选拖出选区→拖动内部移动选中像素（源区透明、单次撤销）；复制→粘贴生成浮动像素（子菜单出现 拖动定位/确认/取消）并确认落点；图形工具拖出绿色斜线（一次撤销）；保存后顶栏「已保存」、文件写回且生成 .bak。已知限制：选区仅方框（无套索/魔棒）、包围框为静态双色虚线（非蚂蚁线动画）、调整大小预览为示意而非真实缩略图、HSV 色环内无三角模式/藏色模式。
  - 查看器背景：图片查看器右上「背景 · 灰」展开 灰/白/棋盘格；切白底像素采样 RGB(255,255,255)、棋盘格截图确认透明区透出灰白棋盘与半透明紫色块叠加、灰底为暗灰；透明测试图/临时目录已清理，应用回到仅 welcome.md 干净状态。

---

### pn30：白灰 UI 配色 + 全 UI endpix 同款阴影 + 45°网格/星星/渐变阴影新图标 + 代码检查三行说明条（2026-12-25）

- 用户需求：① 蓝色 UI 配色改为白灰配色；② 全部 UI 显示 endpix 同款 UI 阴影；③ 应用图标缺白灰色渐变阴影，图标底部横线与竖条改成 endpix 图标的星星，图标背景网格线和 endpix 差不多但方向切到 45°；④ 点击代码检查提醒时在标签栏下最多显示三行这类报错的说明，不影响其他屏幕操作。
- 实现：
  - 配色：`Theme.kt` Accent `#4099FF`→`#E6E6E6`、AccentSoft→`0x29E6E6E6`；`FileTypes.kt` Blue/LightBlue→`#E6E6E6`/`#C8C8C8`；全仓 grep 确认 UI 无蓝色 chrome（语法 TokenColors 保留）。
  - 阴影：复用 `SoftShadow.kt`（与 endpix `EpEffects.epSoftShadow` 同算法/数值），补到核心按钮/芯片/徽标/标签/快捷栏/选区条、文件管理器路径条/权限条/树徽标/缩略图/底栏按钮、编辑器顶栏按钮/标签/字号步进/说明条、媒体查看器背景切换/缩放/提示/编辑菜单/信息卡/圆钮/胶囊、轻量像素编辑器工具列/色块/底栏/子菜单/HSV/调整大小/调色板/颜色菜单、设置/抽屉/详情/属性/翻译/音效转换/标签信息等全部 UI 表面；子菜单/面板/对话框保持 14–16dp strong，独立按钮/色块 4–6dp。
  - 图标：重写全部 25 个 `ic_launcher*.png`（`mipmap-{mdpi..xxxhdpi}`）：近纯黑底 + 45°浅灰菱形网格（自适应 432 层 pitch 40px/线宽 4.2px；legacy 192 pitch 27px/线宽 2.5px）；保留白色圆头 `</>`；删除底部虚线与竖向方块光标，改成 endpix 同款白色圆角五角星；`</>` 与星加白→灰渐变柔和投影（+10/+12 偏移、blur 5.8、alpha 0.72）；background/foreground/monochrome/legacy/round 全套。
  - 说明条：新增 `RwIssueExplain.kt` 分类说明；`EditorScreen` 点击 `RwDiagnosticsPanel` 条目时设置 `issueExplain`（跳转逻辑不变），在代码区顶部 overlay 绘制带阴影说明条（`maxLines=3`、Ellipsis、7s 自动消失、切标签/无错误清空），无 pointerInput/clickable 不拦截触摸，不改变布局。
- 真机验证（vivo V2314A / Android 15，pn30 release 4,025,155 B）：
  - 文件管理器：文件夹图标/底栏按钮/路径条全部白灰无蓝色；顶栏按钮、路径条、文件夹徽标、缩略图、底栏按钮均带柔和底部阴影；背景星盘无文字、圆心靠左、外缘到右。
  - 编辑器：顶栏按钮/活动标签/快捷栏按钮带阴影；`pn30_test.ini` 3 个报错（代码不在任何 [节] 内 / 值类型错误 / 未知代码名）；点击 L1 后标签栏下出现 2 行说明条「缺少所属节：所有 代码名: 值 必须写在某个 [节] 标题下面。请在代码前补上正确的节头（如 [core]、[graphics]、[attack]、[movement]），不要写在文件开头或节外。」（≤3 行）；随后直接点击说明条覆盖区域的代码行，光标定位到第 1 行第 12 列并弹出待填入面板/键盘，确认非模态不拦截操作。
  - 查看器：右上编辑/背景/缩放徽标、提示胶囊均带阴影且白灰配色；轻量像素编辑器左 6 工具、右调色板色块、底栏按钮、缩放徽标、保存按钮均带阴影，选中工具白边白字，无蓝色 chrome。
  - 桌面应用抽屉：endmce 图标为黑底 45° 菱形网格 + 白色 `</>` + 白星 + 白灰渐变阴影，清晰可辨，与 endpix 图标同族且区分明显。测试文件/标签已清理，应用回到仅 welcome.md。
- 说明：pn30 期间 m4 子代理连续两次模型请求失败未产出改动，本版本 UI 改色/阴影/图标/说明条由主代理直接实现。
- 发版：commit/tag 见 git；GitHub Release 资产 `endmce_native_latest.apk` 4,025,155B，sha256 `d626e9afd20d767bb18d2b6149737f53ca98f1814ca1689df98d884dbae25d2d`。

---

### pn31：按 MT 管理器 `.Rw_Shell.mtsx` 原样修正 Rusted Warfare Shell 语法高亮（2026-12-26）

- 用户反馈：之前提供的 `.Rw_Shell.mtsx` 是 MT 管理器的语法，要求重新修正高亮。对照真机 MT Manager 打开同一测试文件逐像素比对（MT 文本编辑器直接加载该语法）后重写。
- Rust（`rust/endmce-core/src/syntax.rs`）：新增 `TokenKind::ColorLiteral=14`、`LexState::RwSingleString`、`LexState::RwContinued`；删除旧近似 `lex_rw_expr/lex_rw_dollar/lex_rw_backtick`，实现 faithful 规则（区域/捕获组/规则顺序见上表）；`languages.rs` `rw_shell.extensions` 增加 `rw_shell`（`.Rw_Shell`）。
- Kotlin：`Theme.kt` 新增 `Palette.RwText`/`Palette.RwTokenColors`（MT 暗色实测值）；`CodeEditorView.kt` 新增 `rwShellMode`/`rwTextPaint`/`rwTokenPaints`（errors 粗斜体下划线、wai 粗斜体、comment 斜体）/`drawRwColorLiteral`（parseColor 色块）；`EditorScreen.kt` 在工厂与 update 中按 `languageId=="rw_shell"` 调 `setRwShellStyle`。
- 真机验证（vivo V2314A / Android 15，pn31 release）：用与 MT Manager 相同的 `pn31_test.ini` 对比：`# comment line` 灰斜体、`#!broken shebang` 红粗斜体下划线、`[core]` 默认色粗斜体、`name:`/`price:` 橙 `#C17C41`、`100` 钢蓝 `#6897BB`、`color: #FFAA00` 黑底色块黄字、`alpha: #80FF0000` 白底色块粉字、`x = ${a + 1}` / `y = $(add $a 10)` / `z = \`my-func $b\`` 的 `$`/`{a + }`/`1`/`(add`/`$a`/`10`/`)`/反引号函数名/`$b` 配色与 MT 截图一致；`rw_shell` 风格仅作用于 rw_shell 文件（welcome.md 等语言不受影响）；`.ini/.txt/.template/.Rw_Shell` 识别通过；测试 31 全过。注：含非法 INI 行的 shell 测试内容仍会叠加 endmce 自身的红色代码检查覆盖（与 pn30 及之前一致的校验行为）；有效模组 INI 行高亮与 MT 一致。测试文件已删除，应用回到仅 welcome.md。
- 发版：commit/tag 与 Release 见下（pn31）。

---

### pn32：RW 1.15 源码语义校验重写 + 当前 INI 节/变量索引待填入（2026-12-26）

- 用户需求：用本地/仓库还原好的 RW 1.15 游戏源码重新写报错类型和内向检查报错类型，补全所有代码的类型和变量报错以及可填充类型；待填入在存在当前 INI 时允许索引当前文件已有的节或变量（例如复制节、内存变量等）。
- 数据（仅派生事实，不含源码）：从还原源码提取并重新生成 `assets/rw_field_specs.tsv`（1329 行），修正 `attack shootDelay`/`projectile life,wobbleFrequency`/`leg moveWarmUp`/`effect trailEffectRate` 等为 time、`projectile friendlyFire`/`leg targetHeightRelative` 为 bool、`projectile areaRadius`/`decal addBodyFrameMultipliedBy` 为 int、`decal basePosition/drawLineTo` 为 logic_unit、`core footprint/constructionFootprint/displayFootprint` 为 rect、`animation playbackRate` 为 logic_number、`core isLocked` 为 bool 而 action `isLocked` 为 logic_bool，并补全 `sendMessageWithData`→memory_kv 及全部枚举常量。
- 校验（`RwValidator`）：严格按源码解析器——`getBooleanWithDefault` 仅 true/false/1/0；`getFloatWithDefault` 为静态浮点（不接受 s/ms）；`getTime/getRate` 仅小写 `s`（源码 parseTime 不处理 ms）；`Color.parseColor` 仅 #RRGGBB/#AARRGGBB 或颜色名；精确枚举（MovementType/ActionKind/TeamRelation/ExplosionType 等）；整数 32 位、rect 四整数；LogicNumber/LogicUnit 表达式基本检查。内存：canonical 类型冲突（boolean/bool、float/number 等价）、`defineUnitMemory`/`@memory` 冲突提示、`setUnitMemory`/`updateUnitMemory` 解析（仅 `=`、数组 `[下标]`/`not null`、变量未定义、标量误用下标、数组缺下标、下标非数值、字面量类型不匹配、null 限制）、`sendMessageWithData` 通用键值、`shrinkArrays` 仅 number[]/unit[]、logic 中 `memory.NAME` 未定义。节/引用：`@copyFromSection` 目标存在/有键/禁自引用/循环检测/10 层限制；turret copyFrom 自引用/目标不存在、projectile 引用、leg/arm copyFrom 索引范围、altProjectile 需 altProjectileCondition、decal basePosition 互斥；`core copyFrom` 文件继承场景放宽同文件目标缺失误报。跨键：total_frames≥1、cooldown 0–120s、streamingCost/switchPriceWithStreamingCost/resourceRate 互斥、canNotBeDirectlyAttacked 与 tags 限制互斥、修复 tags 需 canRepairUnits/Buildings、maxTransportingUnits≥0、teamColoringMode 与 teamColorsUseHue 互斥、ai_upgradePriority -1 或 0–1、forceUnloadTransportNow_onlyOnSlot、autoTriggerOnEventRecursionLimit 0–50、action streamingCost 互斥；hiddenAction_/canBuild_ 重复键始终报错。
- 当前 INI 索引（新 `RwDocIndex.kt`）：解析当前文档节与键、turret_/projectile_/effect_/action_/animation_/resource_ 等节后缀、`@memory`/`defineUnitMemory` 内存变量（首次定义 canonical）、`[core] name` 当前单位名、逐行所属节；由 `EditorScreen` 校验任务计算并交给 `CodeEditorView`，`RwFieldFill` 与 `RwValidator` 共用。
- 待填入（`RwFieldFill`）：按节使用精确字段类型；提示与选项按源码：严格 bool、静态 float、time/rate（无 ms）、color 6/8 位或颜色名、精确枚举常量、rect；`@copyFromSection` 列出当前文件其他有键节；`setUnitMemory`/`updateUnitMemory` 列出当前文件内存变量赋值模板；`sendMessageWithData` 列出变量键值；`shrinkArrays` 只列 number[]/unit[] 数组；`isLocked` 等逻辑字段列出 bool 内存变量 `memory.xxx`；LogicNumber 列出数值变量；`turret copyFrom`/projectile/effect/action/animation/resource 引用列出当前文件节后缀；单位字段增加「当前单位」分组；价格/资源字段列出当前文件资源。
- 说明条（`RwIssueExplain`）：新增内存变量/赋值、复制节（@copyFromSection）、引用目标/互斥分类，更新值类型/语义限制/重复键说明。
- 测试：`cargo test` 31 passed；JVM 回归 `RW32 checks=119 ok`、原有 `REGRESSION cases=77 failed=0`；官方 RW 1.15 assets/units + builtin_mods 共 134 个代码文件 `filesWithIssues=0 issues=0`。
- 真机验证（vivo V2314A / Android 15，pn32 release 4,071,422 B）：打开 `pn32_test.ini` 代码检查 8 条（L7 严格 bool 拒 if 条件、L10 未知内存类型、L11 250ms 拒 time/rate、L15 teamColoringMode/hue 冲突、L18 memory.missing 未定义、action_c 复制节不存在、setUnitMemory unknown、turret copyFrom 自身）；点击 L7 标签栏下显示 3 行源码语义说明条且不拦截编辑；`shrinkArrays` 待填入展开仅显示当前文件 `nums 数值数组`/`units 单位数组`；`@copyFromSection` 展开显示当前文件 9 个节（core 10 键 / graphics 3 键 / action_a 4 键 / action_c 3 键 / decal_a 1 键 / turret_1 3 键…，排除自身 action_b）；`setUnitMemory` 展开显示 `ready=true`/`score=0`/`target=null`/`nums[0]=0` 等 10 项当前变量模板；action `isLocked` 展开显示 true/false + `memory.ready`/`memory.flags`/`memory.extra` 当前 bool 变量；测试后关闭标签并删除测试文件，设备恢复仅 welcome.md。

---

### pn33：UI 全局动效补全（2026-12-26）

- 用户需求：UI 方面例如栏/侧面栏展开和显示弹窗什么的都需要动画。
- 说明：建立 UI 动效统一节奏（FastOutSlowInEasing，进入约 140–220ms / 退出约 120–160ms，轻微位移/缩放/淡入淡出，保持扁平克制、不改变布局与功能）；侧栏/抽屉（文件管理侧栏、编辑器文件侧栏、代码表侧栏、屏幕切换、搜索栏、代码检查面板）原有动画保留。
- 弹窗：`Dialogs.kt` FlatDialog 增加返回/点外部关闭时的 150ms 退场（scale→0.92、alpha→0、rise→14dp，动画结束再回调 onDismiss，退场期间不再重复触发）；`LightHsvDialog` 新增遮罩淡入 + 面板 0.90→1 / 上浮 20dp / 淡入 + 由 `LightImageEditorScreen` 外层 AnimatedVisibility 淡出；图片查看器「编辑」Popup 用 `popupRendered` 保持挂载 150ms，实现从右上锚点 scale 0.88→1、alpha 0→1、-10dp→0 的入场与退场。
- 侧栏/子菜单/栏：轻量图片编辑器 5 组工具子菜单、颜色菜单、浮动像素确认/取消条从 `if` 改为 `AnimatedVisibility`（淡入 + 从按钮方向 ±it/6 滑入 + 0.94 缩放，退出反向，切换画笔/橡皮 `key(openMenu)` 重播）；代码表分类展开/折叠与编辑器文件树用 `LazyColumn.animateItem` 平滑重排，编辑器抽屉树箭头改用 `animateFloatAsState` 旋转；文件管理 PermissionBanner 高度展开/收起 + 淡入淡出。
- 编辑器/提示：`EditorScreen` 代码检查说明条由 `if` 改为非模态 AnimatedVisibility（淡入 + 顶部 -it/4 滑入，退出淡出下滑，仍不拦截触摸、最多 3 行、7 秒消失）；`AppRoot` 底部 toast 淡入 + 上移 + 0.94 缩放，退出淡出下移缩放（记住最后文本避免退场空白）；`CodeEditorView` 新增 completionAnimator/assistAnimator：补全弹窗 140ms 淡入+0.94→1 缩放；待填入面板首次出现 150ms / 展开折叠 130ms 淡入+顶部锚点 0.90→1 缩放，`onDetachedFromWindow` 取消，动画只影响绘制、命中矩形保持最终布局。
- 重要环境发现：测试机 vivo V2314A 的 `window_animation_scale / transition_animation_scale / animator_duration_scale` 全为 0（系统关闭动画），会导致 Compose/ValueAnimator 动画看起来全部瞬移；已恢复为 1 并在此设置下完成真机动画验证。
- 验证：`cargo test` 31 passed；`RW32 checks=119 ok`、`REGRESSION cases=77 failed=0`、官方 134 个 RW 1.15 文件 0 误报；真机 screenrecord 逐帧确认：文件管理侧栏 10 帧滑入、FlatDialog 打开缩放淡入/返回键退场、说明条多帧淡入上滑、图片编辑弹窗缩放淡出、轻量编辑器子菜单半透明滑入、HSV 面板 0.90→1 上浮、待填入展开多帧过渡（点击 chip 「score=0」仍精确填入）、补全弹窗淡入；交互回归（抽屉关闭、HSV 返回、颜色菜单、子菜单点击画布关闭、放弃修改弹窗、标签关闭）正常；测试文件与录屏已清理，设备恢复仅 welcome.md。
- 备注：m4 子代理再次 Model request failed 无产出，本版本动效由主代理直接实现。

---

### pn34：轻量编辑调色板与工具栏对称 + INI 颜色代码下划线/HSV 调色/白灰背景（2026-12-26）

- 用户需求：轻量编辑的 HSV 调色盘数量要和工具栏对称；INI 文件颜色代码需要下划线显示，额外操作为进入 HSV 调色板调整，以及 16 进制颜色显示在当前颜色代码中；如果颜色代码颜色与背景相近（如灰色、深黑），十六进制代码里需要额外生成白灰色背景作为背景显示。
- 轻量图片编辑器（`LightImageEditorScreen.kt`）：右侧调色板列改成与左侧工具栏完全对称的 6 格 42×42 色块（列宽 42dp、高 272dp = 6×42+5×4、间距 4dp，均垂直居中），32 色可滚动，滚动列表末尾放「更多颜色」按钮；原 26×16 色块与固定底部更多按钮移除。
- INI 颜色渲染（`CodeEditorView.kt` + 新 `RwColorCode.kt`）：`drawRwColorLiteral` 重写——不再用 MT 的黑/白实心色块反色文字，而是：文字使用颜色本身、下方绘制同色圆角下划线；计算与编辑背景 `#161616` 的 WCAG 对比度，<5:1 的颜色（如 `#808080`、`#404040`、`#000000`、`#80FF0000`）绘制白灰 `#E6E6E6` 背景片并返回按 alpha 合成到该背景的字色/下划线色；亮色（`#FFAA00`、`#FFFFFF`）无背景直接彩字+彩下划线。
- 颜色代码交互：`CodeEditorView` 新增 `Listener.onColorLiteralTap(start,end,argb,literal,line)` 与 `colorLiteralAt(x,y)`；RW Shell 模式单击颜色字面量（非双击选词/拖动）即回调并阻止键盘弹出；新增 `setColorPreview(start,end,argb,text)` / `clearColorPreview()`，预览时在 token 原位置绘制新颜色与新十六进制文本（不修改文档、不产生撤销/不触发校验）。`EditorScreen` 接入 HSV overlay（复用 `LightHsvDialog`，AnimatedVisibility 淡入淡出）：打开时记录 docId/start/end/原文本/是否 8 位、隐藏软键盘；`onColor` 只更新预览与 `colorEditColor` 普通 IntArray（不触发 Compose 重组）；确认时一次 `nativeReplace` 写入格式化颜色（保留 6 位 `#RRGGBB` 或 8 位 `#AARRGGBB`）并 `refreshNow()`；取消清除预览还原；切标签自动清预览。
- 真机验证（vivo V2314A / Android 15，pn34 release 4,071,422 B）：pn34_colors.ini 中 `#FFAA00` 黄字黄下划线无背景、`#FFFFFF` 白字白下划线、`#808080`/`#404040`/`#000000` 显示白灰背景+彩字+下划线、`#80FF0000` 半透明红在浅底上合成粉色；点击 `#808080` 打开 HSV 初始 `#808080`，在 SV 方块选色到 `#D23232` 实时预览，点确认后第 11 行变为 `#D23232`（单次替换，文档变未保存）且按新对比度显示白灰底；再点 `#000000` 改色后点取消，文档保持 `#000000` 未变、预览清除。轻量编辑器打开 `pn34_test.png`：左右两列各 6 个 42dp 方块上下对齐；测试文件/标签清理，设备恢复仅 welcome.md。
- 测试：cargo test 31 passed；`RW32 checks=132 ok`（新增 RwColorCode 13 项：6/8 位解析、非法长度、格式化、对比度判定、白灰背景合成）、`REGRESSION cases=77 failed=0`、官方 134 个 RW 1.15 文件 0 误报。

---

### pn35：背景轴心同心修复 + INI 单位预览悬浮窗（2026-12-26）

- 用户需求：第一，背景那边还有个十字中心圆形偏了、没在中间；第二，开始制作单位预览功能——首先在 INI 文本模式右上角显示悬浮窗，显示单位图像（包含运动帧、影子、各个图像组成），图像内部背景使用棋盘格。
- 背景修复（`FileManagerBackground.kt` / `AstrolabeTheme.kt`）：根因是旋转层使用 `Modifier.offset(...).requiredSize(sideDp)` 超大方形子画布（side≈1912px > 屏幕宽 1080px），Compose 会把超出父约束的 requiredSize 子项居中，额外产生 `(1080-1912)/2 = -416px` 水平位移；指南针/十字（直接画在全屏 Canvas 的 axis 上）与所有旋转圆环因此错位，看起来十字中心圆形不在圆盘中心。修复：删除 requiredSize 子画布，三层旋转层改为全屏 `Canvas(Modifier.fillMaxSize())` + `withTransform({ rotate(angle, axis) })` 并把 `axis` 传入 `drawFmOuterDial/drawFmRete/drawFmZodiac`（AstrolabeTheme 对应 `drawOuterDial/drawInnerOrbits/drawZodiac`），圆环、星座、罗盘、径向辉光全部共享同一 axis；`FM_AXIS_Y`/`AXIS_Y` 由 0.48 改为 0.5 垂直居中；axis.x=0.085w 保持指南针星完整不被左边缘裁切，外缘仍 0.97w 靠右边缘。真机提亮截图确认：罗盘中心与各同心环/刻度环/外场居中重合，外缘扫到屏幕右缘，垂直居中。
- 单位预览（新增 `RwUnitPreview.kt` + `EditorScreen.kt` 集成 + `AppState.readPathBytes`）：
  - 入口：`.ini` 且包含 `[graphics]` 的 RW 文本文件，在编辑区右上角显示可折叠悬浮窗（宽 136dp，标题「单位预览」+ 帧号 `x/n` + 旋转箭头；点击标题折叠/展开；说明条出现时顶部 padding 6→66dp 平滑下移）。
  - 预览框使用棋盘格背景（#2A2E35 / #3A3F48 7dp 格，`drawPreviewCheckerboard`），若 image 缺失/无法解析显示「未填写 image」或「缺少 image：xxx」。
  - 解析：`[core] name/globalScale`、`[graphics] image/image_back/image_back_always_use_full_image/image_turret/image_shadow(AUTO/AUTO_ANIMATED/NONE/文件)/shadowOffsetX/shadowOffsetY/image_shadow_frames/image_offsetX/Y/H/imageScale/scaleImagesTo/turretImageScale/scaleTurretImagesTo/total_frames/frame_width/frame_height/default_frame`；运动帧读 `[graphics] animation_moving_start/end/speed`（兼容 `animation_move_*` 与 `[animation_moving]/[animation_move]` 的 start/end/speed），按 speed*1000/60 夹在 70–400ms 循环 start..end；无运动动画时保持 default_frame 静止。`[turret_*]` 读 x/y/image/idleDir（image 空时回退 `[graphics] image_turret`），`[leg_*/arm_*]` 读 x/y/image_leg/image_middle/image_foot/image_end 并解析 copyFrom 继承；按 RwPathResolver 解析本地/ROOT/CORE/SHARED/压缩包虚拟路径，AppState.readPathBytes 读取，BitmapFactory 解码，24 张 LRU 缓存（不 recycle 旧图避免重组崩溃）。
  - 绘制：按游戏语义计算 imageScale=(scaleImagesTo>0 ? scaleImagesTo*globalScale/frameWidth : 1) * (imageScale!=1 ? imageScale : 1)、turretScale 类似；帧矩形按 framesPerRow 切分；层次为影子（AUTO/AUTO_ANIMATED 用当前帧 PorterDuff SRC_IN 黑色 0x99 剪影 + shadowOffset；显式 shadow 图按 image_shadow_frames 切帧或整图 + 偏移）→ image_back（alwaysFull 自然尺寸或拉满主帧）→ 腿/臂图像（x,y）→ 主图当前帧 → 炮塔图像（x,y）；所有层按世界坐标合并包围盒自适应缩放居中（10dp 内边距）。摘要显示「本体 · 影子 · 背图 · 炮塔 N · 腿 N」，最多两行。
  - 说明/限制（首版）：炮塔按 x,y 居中绘制、未做 idleDir/本体旋转；腿/臂图像为静态位置近似；SHARED:/CORE: 依赖可访问的游戏根目录，否则按缺失显示；decal/shield/动画关键帧（body_0.8s 等）暂未解析，后续迭代。
- 真机验证（vivo V2314A / Android 15，pn35 release 4,087,806 B）：测试模组 `/sdcard/pn35mod`（mod-info + units/pn35_tank.ini + body 3 帧 spritesheet + turret + shadow + back 图）：① 文件浏览器提亮截图确认罗盘/圆环/外场同心且垂直居中、外缘到屏幕右缘；② pn35_tank.ini 右上角预览显示棋盘格 + 蓝色车体 + 绿色炮塔 + 偏移黑色 AUTO 剪影，录屏逐帧确认帧号 1/2/3 循环且轮胎纹理随帧变化，摘要「本体 · 影子 · 炮塔 1」；点标题折叠为小胶囊、再点展开；③ pn35_shadow.ini 显示背图棕色底板 + 双炮塔（x=-10 / x=12）+ 显式 shadow.png 偏移 + default_frame=1 静止显示 2/3，摘要完整「本体 · 影子 · 背图 · 炮塔 2」；测试后关闭标签、删除 /sdcard/pn35mod 与 /sdcard/rec_preview.mp4，设备恢复仅 welcome.md。
- 测试：cargo test 31 passed；RW32 checks=132 ok；REGRESSION cases=77 failed=0。

---

## 五、构建与运行

### 依赖

- JDK 17、Android SDK Platform 36 / Build-Tools 36.0.0、NDK `27.2.12479018`
- Rust stable（已验证 1.100.0）+ 目标 `aarch64-linux-android`、`x86_64-linux-android`：
  `rustup target add aarch64-linux-android x86_64-linux-android`
- `cargo-ndk`：`cargo install cargo-ndk --locked`

### 命令

```bash
# 1) 内核单元测试（宿主 Windows/Linux/macOS 直接跑）
cd rust && cargo test -p endmce-core

# 2) 构建 APK（Gradle 的 cargoBuild 任务自动调用 cargo-ndk 生成 jniLibs）
cd ..
./gradlew assembleDebug          # Windows: gradlew.bat assembleDebug
# 输出：app/build/outputs/apk/debug/app-debug.apk
```

`app/build.gradle` 里 `cargoBuild` 会用 `cargo ndk -t arm64-v8a -t x86_64 -P 26 build --release -p endmce-jni`
编译 Rust 并输出 `app/src/main/jniLibs/<abi>/libendmce.so`；`preBuild` 自动依赖它。
Release 构建需在 `keystore.properties` 配置签名（未配置时 `assembleRelease` 生成未签名包）。

### 真机安装备注（vivo）

`adb install -r -t app-debug.apk` 后系统会弹 `PackageInterceptActivity`，点「继续安装」（1080×2388 屏幕约 (540, 2128)）。

---

## 六、路线图（接近 MT 管理器 · 最高性能 · 最低错误率）

**编辑能力**
- 选区 / 复制 / 剪切 / 粘贴 / 全选；多光标；行操作（移动 / 复制 / 删除）；正则查找替换
- 自动缩进增强（回车后括号层级）、自动补全括号、编码转换与换行切换 UI、只读模式 / 超大文件模式

**文件管理（向 MT 管理器看齐）**
- ~~全部文件访问~~（已完成 `MANAGE_EXTERNAL_STORAGE` + 展开式文件树）；继续做：双栏 / 多窗口、书签与最近文件、隐藏文件过滤开关、多选与批量操作
- 压缩包 / APK 浏览与直接编辑（ZIP / APK / JAR / DEX 基础查看）、十六进制编辑器、批量重命名 / 批量搜索替换
- 文本 diff、编码修复（乱码恢复）、文件属性与校验和

**性能上限**
- token 缓存改为按窗口 LRU 释放（支持数百万行文件常驻低内存）、后台线程预热高亮、行索引分块
- 文本渲染评估 GPU 路径（Skia / wgpu）与超长行分块；release 构建在真机跑基准并记录在 `docs/bench.md`
- JNI 批量接口合并、启动路径懒加载、内存与帧时间自动基准回归

**错误率下限**
- `cargo-fuzz` 对词法 / 编辑 / 搜索 / 编码解析做持续模糊测试，语料入库
- JNI 契约测试（Kotlin 侧 instrumentation 测试覆盖每个 native 接口与异常路径）
- 崩溃恢复草稿、自动保存、操作日志；CI 跑 `cargo test` + `cargo clippy -D warnings` + Gradle + 模拟器 smoke
- 语言定义 DSL 化并带一致性校验；Markdown / HTML 内嵌语言高亮

**模块化扩展**
- 插件 / 语言包热加载（WASM 沙箱）、LSP / DAP 客户端；`endmce-core` 复用于桌面端与 CLI

---

## 许可

PolyForm Noncommercial License 1.0.0（见 [LICENSE](LICENSE)）。免费仅限非商业用途，禁止商用。
