# endmce — end Modular code editor

安卓平台 · Rust 内核 · 彩色单色扁平化 UI 的模块化代码编辑器（版本 **pn72**，包名 `com.endmce.app`，minSdk 26 / targetSdk 36，arm64-v8a + x86_64）。

面向 Rusted Warfare 模组制作与日常文件管理：代码编辑、文件管理、模组工具、媒体/图片处理与浏览器一体化，核心文本引擎用 Rust 实现。

---

## 下载

最新版本见 [GitHub Releases](https://github.com/rtjmjs-a11y/endmce-native/releases/latest)，资产固定为 `endmce_native_latest.apk`。

> Android 17 侧载安装的特殊权限（所有文件访问 / 安装未知应用）需先在系统「应用信息」右上角 ⋮ 中允许「受限设置」，应用内会给出引导。

---

## 功能简要

### 代码编辑
- Rust 内核文本引擎：大规模文档流畅编辑、精确撤销/重做、查找/替换、跳转行、字体大小调节（含双指缩放）。
- 14+ 语言语法高亮，原生适配 Rusted Warfare Shell（`.ini` / `.txt` / `.template`，含三引号字符串、宏、逻辑表达式与表达式着色）。
- RW 代码表补全与「待填入」、整行中文注解、宏展开、ROOT/CORE/SHARED 与 `[core] copyFrom` 文件引用长按预览（全文上下滚动、复制文本、显示注释与中文代码注解）及跳转、`[core]` 生命/护盾/能量/治疗/修复/回收恢复速度「换算」计算器（按 1.15 源码 60 帧/秒双向换算每秒恢复量并填入字段）、右侧代码表、RW 语义校验与报错说明/修复。
- 编码识别与保留（UTF-8 / UTF-16 / GB18030、BOM、LF/CRLF）；编辑草稿防丢与崩溃/后台恢复。

### 文件管理
- 申请「所有文件访问」后管理全盘文件；单层聚焦展开式文件树，路径栏原地编辑跳转，侧栏位置/快捷目录/书签。
- 新建、复制、移动、重命名、分享、属性、删除；同名冲突处理；`.bak` 自动备份与一键复原。
- `.rwmod` / `.zip` / `.apk` 作为虚拟文件夹浏览，压缩包内文本可直接编辑并原子重打包写回。
- `.tmx` 地图：手机已安装 endpix 时，编辑器右上角显示「endpix 打开地图」，一键把本地/压缩包/Android data 中的 TMX 发送到 endpix 地图编辑器加载。

### Rusted Warfare 模组工具
- 单位预览与工程模式：按游戏源码绘制含 `[decal_*]` 贴花（全部图层/顺序/堆叠/帧/相对与绝对偏移/旋转/缩放/基准绑定/贴花阴影）；支持 `[core] copyFrom` 继承链、`all-units.template` 与 `@copyFromSection` 合并后加载预览/工程；工程界面侧栏列出全部绑定结构（本体/影子/背图/炮塔/开火点/腿臂/贴花），图像位置编辑器独立调整每张图并支持 1px / 浮点任意精度（画布拖动、步进、数值输入），修改写回当前 INI（可覆盖继承值）。
- `rwmod` 语法高亮、代码补全、单位模板校验与基础代码快捷填充、报错类型说明条。

### 图片与媒体
- 图片查看、视频/音频播放与信息展示；音效转换（OGG/Opus）。
- 轻量单图层图片编辑器：画笔/橡皮/油漆桶/图形/框选/裁剪/缩放、调色板与 HSV、灰度预览开关、棋盘格与网格线样式（颜色/大小）、与 endpix 图像编辑联动。

### 浏览器
- 高性能多标签浏览器、简洁主页；爱给网正在播放的音效可一键捕获并转为 OGG 导出到所选文件夹（含文件夹选择）。

### Android/data 访问
- 无需 Root / Shizuku：内置无线调试 ADB，通知栏输入 6 位配对码完成配对，随后自动重连，可浏览、读取、写入 `Android/data` 与 `Android/obb`（兼容 Root / Shizuku）。

### 外观与交互
- 扁平化 UI、星盘背景/自定义图片或 HTML 背景（手机竖屏预览、裁剪区域调整）、自定义应用图标快捷方式、可配置底部快捷键栏、横屏模式、应用内更新。

---

## 技术概要

- **UI**：Kotlin + Jetpack Compose + 自定义 `CodeEditorView`（只绘制可见行列、增量窗口加载）。
- **内核**：Rust `endmce-core`（ropey 缓冲、UTF-16 偏移、增量词法高亮、流式搜索、编码与原子保存）+ `endmce-jni`。
- **资源与数据**：RW 代码表与语法定义随 APK 内置；应用数据与缓存存于应用私有目录。

---

## 构建

依赖：JDK 17+、Android SDK Platform 36 / Build-Tools 36.0.0、NDK `27.2.12479018`、Rust stable（`aarch64-linux-android`、`x86_64-linux-android` 目标）与 `cargo-ndk`。

```bash
# 内核单元测试
cd rust && cargo test -p endmce-core

# 构建 APK（自动调用 cargo-ndk 生成 jniLibs）
./gradlew assembleDebug    # Windows: gradlew.bat assembleDebug
# 输出：app/build/outputs/apk/debug/app-debug.apk
```

Release 构建需在 `keystore.properties` 配置签名。

---

## 隐私与网络

- 网络仅用于浏览器访问、应用更新检查与下载；无统计分析或第三方遥测。
- 权限用途：文件管理（所有文件访问）、读取 Android/data（无线调试 ADB / Root / Shizuku）、通知（无线调试配对输入、更新提示）、安装更新（安装未知应用）。

---

## 贡献与许可

欢迎提交 Issue / Pull Request。

许可：[PolyForm Noncommercial License 1.0.0](LICENSE)（免费仅限非商业用途，禁止商用）。
