# 日笺 · 海湾 v2（DayList Bay v2）

一款克制、清爽、**Local-First（本地优先）+ 端到端加密（E2EE）** 的开源跨端待办软件（Windows 桌面浮窗 + Android 手机端及自由缩放桌面小组件 + 轻量 Go 实时同步服务端）。

## 核心特性

- **Local-First 本地优先**：Windows（SQLite）与 Android（Room）均以本地数据库为主库，零网络依赖、开箱即用，断网照常新建、编辑、勾选、置顶，联网后后台自动增量合并。
- **端到端零知识加密（E2EE）**：使用 `PBKDF2-HMAC-SHA256 (600,000)` + `HKDF-SHA256` + `AES-256-GCM`（AAD 绑定任务 ID 与版本号），同步服务端和第三方网盘只保存不透明密文，无法读取任何中文标题、正文或日程。
- **跨网秒级实时同步（Go 单文件）**：自建同步服务端使用纯 Go + SQLite WAL 编译为约 **10 MB** 静态单文件（零 CGO，内存约 10–20 MB），通过 **WebSocket 长连接**推送变更，手机 5G 与电脑跨网 **< 1 秒**自动同步。
- **告别手填 URL：一键扫码配对**：电脑端生成 120 秒一次性加密配对二维码，手机端直接扫码 1 秒完成令牌交换与密钥导入。
- **免服务器方案：坚果云 / Nextcloud / 通用 WebDAV**：没有公网服务器的用户可直接接入坚果云免费 WebDAV，按设备分片上传 AES-256 密文，零锁覆盖、跨网可用。
- **克制、好用的海湾体验**：
  - 「本周（周一至周日）」与「未完成」极简分组、置顶优先、已完成折叠；
  - 离线中文自然语言日期时间识别（「明天下午3点开组会」「19:00—19:30」「2027年1月6日」）；
  - Windows 端右下角不抢焦点海湾通知卡片（支持直接完成/稍后提醒）；
  - Android 端支持自由拖动边框缩放的自适应桌面小组件（适配 OriginOS 7 等国产系统）与精准锁屏闹钟。

## 下载安装（GitHub Releases）

前往 [Releases 页面](https://github.com/xwg97/daylist-bay/releases) 下载对应平台文件：

- **Windows 桌面端**：`DayListBay-<版本号>.zip` — 解压后直接运行 `DayListBay.exe`（本地优先，免安装）。
- **Android 手机端**：`DayListBay-<版本号>.apk` — 直接安装，支持桌面自由缩放小组件与扫码配对。
- **Linux 同步服务端（可选自建）**：`daylist-sync-<版本号>` — 零依赖静态单文件（Linux amd64）。

## 仓库结构

```text
daylist-bay-v2/
├── sync-server/    # Go 零知识实时同步服务端 (REST + WebSocket + SQLite + Docker)
├── desktop/        # Windows 桌面端 (PySide6 + SQLite + E2EE + WS + QR)
├── android/        # Android 手机端 (Kotlin + Jetpack Compose + Room + Glance 小组件 + 扫码配对)
├── tools/          # CalDAV / .ics 无损迁移导入工具 & 三端 E2EE 端到端联调脚本
└── .github/        # GitHub Actions 自动测试与发布
```

## 快速自建同步服务（Docker 一键启动）

```bash
cd sync-server
docker compose up -d
```

服务默认监听 `127.0.0.1:8444`，配合 Caddy / Nginx 挂载 HTTPS 反向代理（需转发 `/v1/ws` WebSocket Upgrade）即可跨网使用。注册完个人账号后，可在 `docker-compose.yml` 中将 `DAYLIST_ALLOW_REGISTER` 设为 `"false"` 关闭公开注册。

也可直接运行交叉编译好的单文件静态二进制：

```bash
DAYLIST_ADDR=":8444" DAYLIST_DB="./data/daylist-sync.db" ./daylist-sync-linux-amd64
```

## 无服务器用户（坚果云 WebDAV）

1. 在坚果云网页版「账户信息 → 安全选项」创建一个第三方应用专用密码。
2. 在日笺「多端同步 → 坚果云 / 网盘」填入账号、应用密码及自定义的端到端加密口令即可使用，无需购买任何服务器。

## 本地开发与验证

- **Go 同步服务端测试**：`cd sync-server && go test -v ./...`
- **Android 单元测试与编译 APK**：`cd android && ./gradlew testDebugUnitTest assembleRelease`
- **Go + Windows + Android 三端 E2EE 实时联调**：`python tools/run_3way_e2ee_test.py`

## 开源协议

[MIT License](LICENSE)

### 并行部署注意事项

使用 `sync-server/deploy/install-daylist-sync.sh` 时，系统需提供 Python 3 和 sqlite3 标准库。安装脚本默认关闭注册，服务限制为 192 MB 内存和单核 35% CPU。首次注册请仅在受信任的本机或 SSH 隧道内临时开放注册，完成后恢复 `DAYLIST_ALLOW_REGISTER=false` 并重启该同步服务，核对 `/healthz`。维护任务每小时更新当日 SQLite 在线备份。备份和证书应另外妥善保管。

Android 工程当前的 release 构建使用调试签名，适用于测试。分发正式应用前请配置独立的发布签名，勿提交签名文件或口令。
