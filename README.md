# 日笺 · 海湾（DayList Bay）

一款克制、清爽、**Local-First（本地优先）+ 端到端加密（E2EE）** 的开源跨端待办软件（Windows 桌面浮窗 + Android 手机端及自由缩放桌面小组件 + 轻量 Go 实时同步服务端）。

## 界面预览

| 浅色海湾主界面 | 深海夜色模式 | 详情与清单 | 设置与提醒 |
| :---: | :---: | :---: | :---: |
| ![Windows 浅色主界面](docs/images/windows-main.png) | ![Windows 深海夜色](docs/images/windows-dark-main.png) | ![详情与清单](docs/images/windows-detail-checklist.png) | ![设置界面](docs/images/windows-prefs.png)<br><br>![右下角提醒卡片](docs/images/windows-toast.png) |

## 核心特性

- **Local-First 本地优先与数据主权**：Windows（SQLite）与 Android（Room）均以本地数据库为主库，断网照常新建、编辑、勾选、置顶；支持**回收站一键恢复**、**JSON 完整备份导入/导出**与 **RFC 5545 日历（`.ics`）导出**。
- **端到端零知识加密（E2EE）**：采用 `PBKDF2-HMAC-SHA256 (600,000)` + `HKDF-SHA256` + `AES-256-GCM`（AAD 绑定任务 ID 与版本号），同步服务端和第三方网盘只保存不透明密文，无法读取任何标题、正文或日程。
- **跨网秒级实时同步（Go 单文件）**：自建同步服务端使用纯 Go + SQLite WAL 编译为约 **10 MB** 静态单文件（零 CGO，内存约 17 MB），通过 **WebSocket 长连接**推送变更，手机 5G 与电脑跨网实时同步；支持**网络切换即刻重连**与**已配对设备管理/远程吊销**。
- **告别手填 URL：一键扫码配对**：电脑端生成 120 秒一次性加密配对二维码，手机端扫码 1 秒完成令牌交换与密钥导入。
- **免服务器方案：坚果云 / Nextcloud / 通用 WebDAV**：没有公网服务器的用户可直接接入坚果云免费 WebDAV，按设备分片上传 AES-256 密文，零锁覆盖、跨网可用。
- **高效的日常待办手感**：
  - 「本周（周一至周日）」与「未完成」极简分组、置顶优先、已完成折叠，支持双端**实时搜索与多维筛选**（`Ctrl+F`）；
  - 离线中文自然语言日期时间识别（「明天下午3点开组会」「19:00—19:30」「2027年1月6日」）；
  - **「深海夜色」深色模式**：双端与 Android 桌面小组件均支持跟随系统 / 浅色海湾 / 深海夜色切换，搭配月夜海湾插画与极简无冗余文案界面；
  - **多通道通知/剪贴板捕获**：Android 支持竖屏扫码配对、系统分享、划词「**存为日笺**」、切回 App 剪贴板提示条、控制中心「**剪贴板存日笺**」磁贴、桌面长按快捷方式及分屏拖入；Windows 支持 `Ctrl+Shift+V` 提取剪贴板与全局热键 `Alt+Shift+D` 呼出，自动跳过称呼行、抽取主题与日期时间并保留完整原文；
  - **快捷操作与行内微标**：任务行右侧展示清单进度胶囊（如 `2/4`）或细线备注图标；Windows 右键菜单支持置顶/改期/复制/删除，Android 支持右滑置顶、左滑删除（含撤销）；
  - **正文交互清单（Checklist）**：自动将正文中的 `- [ ]` / `☐` 行渲染为可点击复选框，底层仍保持纯文本；
  - Windows 端右下角不抢焦点海湾通知卡片（另一端完成后自动消重）；Android 端自由缩放桌面小组件与精准锁屏闹钟。

## 下载安装（GitHub Releases）

前往 [Releases 页面](https://github.com/xwg97/daylist-bay/releases) 下载对应平台文件：

- **Windows 桌面端**：`DayListBay-<版本号>.zip` — 解压后直接运行 `DayListBay.exe`（免安装便携版）。
- **Android 手机端**：`DayListBay-<版本号>.apk` — 直接安装，支持桌面自由缩放小组件、分享提取与扫码配对。
- **Linux 同步服务端（可选自建）**：`daylist-sync-<版本号>` — 零依赖静态单文件（Linux amd64）。

## 仓库结构

```text
daylist-bay/
├── sync-server/    # Go 零知识实时同步服务端 (REST + WebSocket + SQLite + Docker + systemd)
├── desktop/        # Windows 桌面端 (PySide6 + SQLite + E2EE + WS + QR + 瘦身打包)
├── android/        # Android 手机端 (Kotlin + Jetpack Compose + Room + Glance 小组件 + 扫码配对)
├── tools/          # CalDAV / .ics 无损迁移导入工具 & 三端 E2EE 联调脚本
├── docs/images/    # 脱敏界面演示图
└── .github/        # CI 自动测试与 Tag 自动发布工作流 (ci.yml / release.yml)
```

## 快速自建同步服务（Docker 一键启动）

```bash
cd sync-server
docker compose up -d
```

服务默认监听 `127.0.0.1:8444`，配合 Caddy / Nginx 挂载 HTTPS 反向代理（需转发 `/v1/ws` WebSocket Upgrade）即可跨网使用。注册完个人账号后，可在 `docker-compose.yml` 中将 `DAYLIST_ALLOW_REGISTER` 设为 `"false"` 关闭公开注册。

也可直接运行静态单文件二进制：

```bash
DAYLIST_ADDR=":8444" DAYLIST_DB="./data/daylist-sync.db" ./daylist-sync-2.2.0
```

### Linux 并行部署注意事项

使用 `sync-server/deploy/install-daylist-sync.sh` 时，系统需提供 Python 3 和 sqlite3 标准库。安装脚本默认关闭公开注册，服务限制为 192 MB 内存和单核 35% CPU，且不会修改服务器上已有的 Nginx / Docker / 证书续期任务。首次注册建议仅在受信任的本机回环地址临时开放注册，完成后恢复 `DAYLIST_ALLOW_REGISTER=false` 并核对 `/healthz`。维护定时器每小时执行单文件 SQLite 在线热备并自动同步更新后的 TLS 证书。

## 无服务器用户（坚果云 WebDAV）

1. 在坚果云网页版「账户信息 → 安全选项」创建一个第三方应用专用密码。
2. 在日笺「多端同步 → 坚果云 / WebDAV」填入账号、应用密码及自定义的端到端加密口令即可使用，无需购买任何服务器。

## 本地开发、签名与自动发布

- **Go 同步服务端测试**：`cd sync-server && go test -v ./...`
- **Windows 桌面端自检**：`pip install -r desktop/requirements.txt && python desktop/bay_v2.py --self-test`
- **Android 单元测试与编译**：`cd android && ./gradlew testDebugUnitTest assembleRelease`
- **Android 独立发布签名**：通过环境变量 `DAYLIST_KEYSTORE_FILE`、`DAYLIST_KEYSTORE_PASSWORD`、`DAYLIST_KEY_ALIAS`、`DAYLIST_KEY_PASSWORD` 传入独立 Keystore（在 GitHub Actions 中配置同名 Secrets 与 `DAYLIST_KEYSTORE_B64`，切勿将签名文件或密码提交进仓库）。
- **自动发版**：推送 `v*` 标签（如 `git tag -a v2.1.0 -m "v2.1.0" && git push origin v2.1.0`），`.github/workflows/release.yml` 将自动构建并发布 Windows ZIP、Android APK 与 Linux 同步服务端。

## 开源协议

[MIT License](LICENSE)
