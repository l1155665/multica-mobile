# Multica 竖屏网页适配与 Android WebView 外壳

本项目提供一套面向自托管场景的 **Multica 竖屏网页适配补丁** 与配套 **Android WebView 外壳**，帮助团队在手机竖屏浏览器或轻量 Android 壳中直接查看收件箱、处理任务、回复评论、上传附件以及创建任务。

> **与上游项目的关系说明**  
> 上游 [Multica](https://github.com/multica-ai/multica) `v0.14.0` 的 `apps/mobile` 目录已包含基于 Expo / React Native 的 iOS 客户端源码。本项目面向自托管场景，提供**竖屏网页适配和 Android WebView 外壳**（基于上游 `v0.14.0` 的网页竖屏补丁与 Android `1.2.0` 外壳），供 Multica 原作者及有手机竖屏访问需求的自托管用户参考和复用。

---

## 功能概览

### 1. 竖屏网页适配补丁（`web-patches/portrait-web-v0.14.0.patch`）

基于上游 `v0.14.0`（commit `3d2dbf62`）导出，涵盖 `apps/web`、`packages/core`、`packages/ui` 与 `packages/views`（含 9 种语言本地化文案及对应测试，共 176 个文件）：

- **竖屏导航与工作台**：底部固定四栏导航（收件箱 / 任务 / 聊天 / 更多），搭配底部「搜任务」「+ 新建任务」快捷栏。
- **单列信息流与滑动刷新**：列表支持下拉刷新与返回后的滚动位置恢复，窄屏下不再横向拥挤。
- **单列详情与子任务页**：任务详情按单列重排，状态、负责人与子任务各自独立整页切换，浏览器/系统返回键按弹层与页面层级回退。
- **全屏建单双模式**：支持「通过智能体创建」与「手动创建」切换，兼容附件上传与草稿暂存。
- **键盘避让与弱网防护**：优化手机端软键盘弹出时的底部输入区避让，以及评论/状态更新未确认回执时的防重复提交提示。

### 2. Android WebView 外壳（`android-shell/`）

源码版本为 `1.2.0`（`versionCode=5`），定位为面向自托管 HTTPS 站点的轻量容器（`minSdk 26` / Android 8.0+，`targetSdk 34`）：

- **不预置任何服务器地址**：安装包不硬编码或自动连接任何默认服务端，首次启动由用户手动填写自己的 `https://` 地址。
- **安全边界**：仅声明 `INTERNET` 权限，禁用明文 HTTP/WS 与混合内容，遇 SSL 证书异常立即拦截；非同源链接交由系统浏览器打开。
- **可选 Basic Auth 加密保存**：若自托管网关前挂有 HTTP Basic Auth，可弹出验证框并选择使用 Android KeyStore（`AES/GCM/NoPadding`）加密保存于本机。
- **原生附件与登录数据清理**：支持调用相册、系统文件选择器与相机拍照上传，支持附件打开/另存为；支持清除本地保存的 Basic Auth 凭据、Cookie、表单与网页缓存/存储，并在 Android 9（API 28）及以上切换 WebView 数据目录后关闭应用（已填写的服务器地址保留）。
- **重新加载前确认**：整页重载在「设置 → 重新加载网页」，页面加载出错后点「重试」也会先确认。主页面还没加载好时，按系统返回键或打开「设置」前会先确认。

---

## 界面预览

以下截图均在隔离测试环境中录制，工作区、任务、评论与附件均使用演示内容，已裁去系统状态栏，仅展示竖屏网页界面效果：

| 收件箱与底部四入口 | 单列任务详情 | 整页状态选择 |
| :---: | :---: | :---: |
| ![收件箱](docs/screenshots/01-inbox.png) | ![任务详情](docs/screenshots/02-issue-detail.png) | ![状态选择](docs/screenshots/03-status.png) |

| 评论与附件预览 | 手动创建任务 | 通过智能体建单 | 子任务独立页 |
| :---: | :---: | :---: | :---: |
| ![评论与附件](docs/screenshots/04-comments.png) | ![手动建单](docs/screenshots/05-manual-create.png) | ![智能体建单](docs/screenshots/06-agent-create.png) | ![子任务页](docs/screenshots/07-subtasks.png) |

---

## 目录结构

```text
.
├── .env.example                       # 构建环境变量与可选地址提示示例
├── android-shell/                     # Android WebView 外壳源码（Gradle 8.7 / Kotlin）
│   ├── README.md                      # Android 工程构建简要说明
│   ├── build-release.ps1              # Windows 签名发布脚本（需外部传入工具与签名目录）
│   └── app/                           # 应用代码、资源与 ServerAddress 单元测试
├── web-patches/
│   ├── portrait-web-v0.14.0.patch     # 面向 Multica v0.14.0 的竖屏网页完整补丁
│   └── README.md                      # 补丁应用与回退简要说明
└── docs/
    ├── 使用教程.md                    # 完整部署、编译、连接与排障教程
    ├── screenshots/                   # 7 张竖屏界面演示截图
    └── third-party/multica/           # 原样随附的上游 Multica v0.14.0 LICENSE 与 NOTICE
```

---

## 快速开始

请先确定你的使用场景，完整步骤与排查方法见 [使用教程](docs/使用教程.md)：

1. **只想要一个手机外壳打开你现有的 HTTPS 版 Multica**  
   直接构建 `android-shell/`：
   ```sh
   cd android-shell
   ./gradlew testDebugUnitTest assembleDebug
   # Windows PowerShell / CMD:
   # .\gradlew.bat testDebugUnitTest assembleDebug
   ```
   安装生成的 `app/build/outputs/apk/debug/app-debug.apk`，打开后填入你自己的 `https://` 地址即可。

2. **想要完整的手机竖屏网页界面（推荐）**  
   先在干净的 Multica `v0.14.0` 工作树根目录应用网页补丁：
   ```sh
   git apply --check /path/to/web-patches/portrait-web-v0.14.0.patch
   git apply /path/to/web-patches/portrait-web-v0.14.0.patch
   ```
   随后在已打补丁的工作树中执行 `make selfhost-build` 从本地源码构建并启动（默认的 `make selfhost` 会拉取官方预编译镜像，本地补丁不会生效；若直接用 Docker Compose，需同时传入上游 `docker-compose.selfhost.build.yml` 构建覆盖文件）。构建上线后，在手机上打开看到底部四栏导航和单列任务详情即说明生效。

---

## 许可与声明

- **上游软件与品牌条款**：`web-patches/` 中的界面补丁派生自 Multica 界面代码，`android-shell/` 中的应用图标来自 Multica 官方资源。上游 `v0.14.0` 的完整 [LICENSE](docs/third-party/multica/LICENSE)（Multica License，包含 Part I 附加条款与 Part II Apache License 2.0）及 [NOTICE](docs/third-party/multica/NOTICE) 原样随附于 `docs/third-party/multica/`。基于本项目的任何构建、修改或再分发均须遵守上游条款（包括保留 Multica 标识、LOGO 与归属信息，以及面向第三方提供托管/商业服务须另行取得上游许可等要求）。

- **本项目根许可**：仓库根目录未放置独立的 `LICENSE`。上游软件及品牌仍适用前述条款。
