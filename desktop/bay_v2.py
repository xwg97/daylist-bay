"""DayList Bay v2 (Windows Desktop) - Full Production Local-First E2EE Client.

Features:
- Local-First SQLite (`daylist_v2.db`) with instant zero-latency writes & offline support
- 3-mode pluggable E2EE sync: Offline / DayList Go Realtime (WebSocket <1s) / Jianguoyun WebDAV
- 1-click QR code pairing popup for phone setup
- Full DayListBay2 UX: Bay Sunrise header, four-edge resize, tray single-instance wake,
  week/todo/completed virtualized History, Picker calendar, Paper auto-save detail with
  date recognition & Copy Body, Prefs 4-tab settings, and bottom-right ReminderToast cards.
"""
from __future__ import annotations

import ctypes
import hashlib
import json
import os
import pathlib
import sys
import tempfile
import winreg
from datetime import date, datetime, time, timedelta

from PySide6.QtCore import QEvent, QPoint, QRectF, QSize, Qt, QTimer, Signal
from PySide6.QtGui import QColor, QFontMetrics, QKeySequence, QPainter, QPainterPath, QShortcut
from PySide6.QtNetwork import QLocalServer, QLocalSocket
from PySide6.QtWidgets import (
    QApplication,
    QComboBox,
    QDialog,
    QFrame,
    QHBoxLayout,
    QLabel,
    QLineEdit,
    QMenu,
    QMessageBox,
    QPlainTextEdit,
    QPushButton,
    QScrollArea,
    QStackedWidget,
    QSystemTrayIcon,
    QTabBar,
    QToolButton,
    QVBoxLayout,
    QWidget,
)

from crypto_e2ee import b64u_encode, derive_keys
from dates import recognize
from local_db import LocalDB, TaskRecord
from secret_dpapi import load_secret_json, save_secret_json
from sync_engine import RelaySyncClient, SyncConfig, SyncEngine, WebDavE2EEClient
from ui_widgets import (
    Choice,
    Paper,
    Picker,
    PrefsDialog,
    Sheet,
    accent,
    action,
    bg,
    build_app_icon,
    confirm_remove,
    font,
    hot,
    icon,
    ink,
    muted,
    pt,
    render_qr_pixmap,
    scene,
    stroke,
    tool,
    txt,
)

APP_VERSION = "2.0.2"

DEFAULTS = dict(
    opacity=100,
    size=14,
    width=372,
    height=526,
    remember=True,
    dock=False,
    startup=False,
    sound=True,
    lead=0,
    snooze=10,
    group=True,
    order=0,
    hide=False,
    interval=60,
)
RUN_KEY = r"Software\Microsoft\Windows\CurrentVersion\Run"


def read_json(path: pathlib.Path) -> dict:
    try:
        obj = json.loads(path.read_text(encoding="utf8"))
        return obj if isinstance(obj, dict) else {}
    except (ValueError, OSError):
        return {}


def write_json(path: pathlib.Path, obj: dict) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=path.parent, mode="w", encoding="utf8", delete=False) as f:
        json.dump(obj, f)
        tmp_name = f.name
    os.replace(tmp_name, path)


def load_settings(path: pathlib.Path, demo_mode: bool) -> dict:
    d = DEFAULTS.copy()
    raw = read_json(path)
    for k, v in d.items():
        if type(raw.get(k)) is type(v):
            d[k] = raw[k]
    for k, lo, hi in [("opacity", 60, 100), ("width", 340, 560), ("height", 420, 900), ("size", 12, 19), ("order", 0, 2)]:
        d[k] = min(hi, max(lo, d[k]))
    for k, vals in [("lead", [0, 5, 10, 15, 30, 60]), ("snooze", [5, 10, 15, 30, 60]), ("interval", [15, 30, 60, 180, 300])]:
        if d[k] not in vals:
            d[k] = DEFAULTS[k]
    if not demo_mode and sys.platform == "win32":
        try:
            with winreg.OpenKey(winreg.HKEY_CURRENT_USER, RUN_KEY) as key:
                d["startup"] = bool(winreg.QueryValueEx(key, "DayListBayV2")[0])
        except OSError:
            d["startup"] = False
    return d


def set_startup(value: bool, demo_mode: bool) -> None:
    if demo_mode or sys.platform != "win32":
        return
    with winreg.CreateKeyEx(winreg.HKEY_CURRENT_USER, RUN_KEY, 0, winreg.KEY_SET_VALUE) as key:
        if value:
            cmd = f'"{sys.executable}"'
            if not getattr(sys, "frozen", False):
                cmd += f' "{pathlib.Path(__file__).resolve()}"'
            winreg.SetValueEx(key, "DayListBayV2", 0, winreg.REG_SZ, cmd)
        else:
            try:
                winreg.DeleteValue(key, "DayListBayV2")
            except FileNotFoundError:
                pass


class ReminderToast(QWidget):
    """Non-focus-stealing bottom-right Bay notification card with Complete / Snooze / Dismiss."""

    def __init__(self, win: "BayV2", key, task: TaskRecord, due: datetime, mins: int):
        super().__init__(None, Qt.Tool | Qt.FramelessWindowHint | Qt.WindowStaysOnTopHint | Qt.WindowDoesNotAcceptFocus)
        self.setAttribute(Qt.WA_TranslucentBackground)
        self.setAttribute(Qt.WA_ShowWithoutActivating)
        self.win = win
        self.key = key
        self.task_id = task.id
        self._title = task.title
        self.mins = mins
        self.setWindowTitle("日笺 · 任务提醒")
        self.setFixedWidth(344)
        self.setStyleSheet(
            """
            QWidget{background:transparent}
            QLabel{background:transparent;color:#18354C}
            QPushButton{padding:6px 11px;border:none;border-radius:8px;background:#EAF3F5;color:#215B69}
            QPushButton:hover{background:#D8EDF1}
            QPushButton#primary{background:#146C80;color:white}
            QPushButton#primary:hover{background:#0E5566}
            QPushButton#closebtn{padding:0;background:transparent;color:#577080;border-radius:7px}
            QPushButton#closebtn:hover{background:#E3EFF2;color:#18354C}
            """
        )
        col = QVBoxLayout(self)
        col.setContentsMargins(18, 13, 14, 13)
        col.setSpacing(7)
        head = QHBoxLayout()
        head.setSpacing(7)
        ico = QLabel()
        ico.setFixedSize(16, 16)
        if not win.windowIcon().isNull():
            ico.setPixmap(win.windowIcon().pixmap(16, 16))
        head.addWidget(ico)
        head.addWidget(txt("日笺 · 任务提醒", 12, accent, True))
        head.addStretch()
        xbtn = action("×", self.close)
        xbtn.setObjectName("closebtn")
        xbtn.setFixedSize(24, 24)
        xbtn.setFont(font(16))
        head.addWidget(xbtn)
        col.addLayout(head)
        body = txt(task.title, 15, ink, True)
        body.setWordWrap(True)
        col.addWidget(body)
        col.addWidget(txt("到期时间  " + due.strftime("%m 月 %d 日  %H:%M"), 13, muted))
        col.addSpacing(3)
        bar = QHBoxLayout()
        bar.setSpacing(7)
        bar.addStretch()
        done_btn = action("完成", self._finish)
        done_btn.setObjectName("primary")
        later_btn = action(f"{mins} 分钟后提醒", self._snooze)
        ok_btn = action("知道了", self.close)
        for b in (done_btn, later_btn, ok_btn):
            b.setFont(font(12))
            bar.addWidget(b)
        self._buttons = [done_btn, later_btn, ok_btn]
        col.addLayout(bar)

    def text(self) -> str:
        return self._title

    def buttons(self) -> list[QPushButton]:
        return list(self._buttons)

    def _finish(self) -> None:
        tid = self.task_id
        w = self.win
        self.close()
        w.complete_by_id(tid)

    def _snooze(self) -> None:
        self.win.snoozes[self.key] = datetime.now() + timedelta(minutes=self.mins)
        self.close()

    def mouseReleaseEvent(self, e):
        if e.button() == Qt.LeftButton and self.rect().contains(e.position().toPoint()):
            self.win.request_wake()

    def paintEvent(self, e):
        p = QPainter(self)
        p.setRenderHint(QPainter.Antialiasing)
        path = QPainterPath()
        path.addRoundedRect(QRectF(0.5, 0.5, self.width() - 1, self.height() - 1), 14, 14)
        p.setClipPath(path)
        p.fillPath(path, QColor("#FBFDFE"))
        p.fillRect(0, 0, 5, self.height(), QColor(accent))
        p.setClipping(False)
        p.setBrush(Qt.NoBrush)
        p.setPen(stroke("#B8D2DB", 1))
        p.drawPath(path)

    def closeEvent(self, e):
        if self.win.popups.get(self.key) is self:
            self.win.popups.pop(self.key, None)
        self.win.place_popups()
        self.deleteLater()
        super().closeEvent(e)


class SyncDialog(Sheet):
    """Clean 3-mode sync & QR pairing dialog (Offline / DayList Realtime E2EE / Jianguoyun WebDAV)."""

    def __init__(self, win: "BayV2"):
        super().__init__(win)
        self.win = win
        self.setFixedWidth(448)
        cfg = win.sync_config

        col = QVBoxLayout(self)
        col.setContentsMargins(22, 18, 22, 20)
        col.setSpacing(12)

        head = QHBoxLayout()
        head.addWidget(txt("多端同步与配对（端到端加密）", 17, ink, True))
        head.addStretch()
        xbtn = action("×", self.reject)
        xbtn.setFixedSize(28, 28)
        head.addWidget(xbtn)
        col.addLayout(head)

        self.tabs = QTabBar()
        self.tabs.setExpanding(True)
        self.tabs.setDrawBase(False)
        self.tabs.setStyleSheet(
            "QTabBar::tab{padding:8px 10px;color:#567487;background:#EBF3F5;border-radius:7px}"
            "QTabBar::tab:selected{background:#146C80;color:white}"
        )
        for label in ("本机离线", "日笺实时同步", "坚果云 / WebDAV"):
            self.tabs.addTab(label)
        col.addWidget(self.tabs)

        self.stack = QStackedWidget()
        col.addWidget(self.stack)
        self.tabs.currentChanged.connect(self.stack.setCurrentIndex)

        # Page 0: Offline
        p0 = QWidget()
        l0 = QVBoxLayout(p0)
        l0.setContentsMargins(0, 6, 0, 6)
        l0.setSpacing(10)
        tip0 = txt("所有待办 100% 保存在本机 SQLite 数据库中，不连接任何外部服务器。", 13, muted)
        tip0.setWordWrap(True)
        l0.addWidget(tip0)
        btn_off = action("切换为纯本机离线模式", self._save_offline)
        btn_off.setObjectName("primary")
        l0.addWidget(btn_off)
        l0.addStretch()
        self.stack.addWidget(p0)

        # Page 1: DayList Go Realtime E2EE Relay
        p1 = QWidget()
        l1 = QVBoxLayout(p1)
        l1.setContentsMargins(0, 4, 0, 4)
        l1.setSpacing(8)
        self.relay_url = QLineEdit(cfg.server_url)
        self.relay_url.setPlaceholderText("例如：https://sync.example.com:8444")
        self.relay_user = QLineEdit(cfg.username)
        self.relay_user.setPlaceholderText("同步账号（2～64 位）")
        self.relay_pass = QLineEdit()
        self.relay_pass.setEchoMode(QLineEdit.Password)
        self.relay_pass.setPlaceholderText("端到端加密同步口令（至少 6 位，服务器不可见）")
        for lbl, w in [("同步服务地址", self.relay_url), ("同步账号", self.relay_user), ("同步口令", self.relay_pass)]:
            l1.addWidget(txt(lbl, 12, muted))
            l1.addWidget(w)

        row1 = QHBoxLayout()
        b_reg = action("注册新账号", lambda: self._relay_auth(register=True))
        b_login = action("登录并实时同步", lambda: self._relay_auth(register=False))
        b_login.setObjectName("primary")
        row1.addWidget(b_reg)
        row1.addWidget(b_login)
        l1.addLayout(row1)

        self.btn_pair_relay = action("生成手机扫码配对码（1 秒连接）", self._show_relay_qr)
        self.btn_pair_relay.setEnabled(cfg.is_relay_ready)
        l1.addWidget(self.btn_pair_relay)
        self.stack.addWidget(p1)

        # Page 2: Jianguoyun / WebDAV E2EE
        p2 = QWidget()
        l2 = QVBoxLayout(p2)
        l2.setContentsMargins(0, 4, 0, 4)
        l2.setSpacing(8)
        self.dav_preset = QComboBox()
        self.dav_preset.addItems(["坚果云（国内免服务器推荐）", "Nextcloud", "自定义 WebDAV"])
        self.dav_url = QLineEdit(cfg.webdav_url or "https://dav.jianguoyun.com/dav/DayListBay/")
        self.dav_user = QLineEdit(cfg.webdav_user)
        self.dav_user.setPlaceholderText("网盘账号 / 邮箱")
        self.dav_pass = QLineEdit(cfg.webdav_pass)
        self.dav_pass.setEchoMode(QLineEdit.Password)
        self.dav_pass.setPlaceholderText("WebDAV 应用专用密码")
        self.dav_secret = QLineEdit()
        self.dav_secret.setEchoMode(QLineEdit.Password)
        self.dav_secret.setPlaceholderText("本地端到端加密口令（多端填一致）")

        def on_preset(idx: int):
            if idx == 0:
                self.dav_url.setText("https://dav.jianguoyun.com/dav/DayListBay/")
            elif idx == 1:
                self.dav_url.setPlaceholderText("https://你的Nextcloud/remote.php/dav/files/账号/DayListBay/")

        self.dav_preset.currentIndexChanged.connect(on_preset)
        for lbl, w in [
            ("网盘预设", self.dav_preset),
            ("WebDAV 目录地址", self.dav_url),
            ("账号", self.dav_user),
            ("应用专用密码", self.dav_pass),
            ("端到端加密口令", self.dav_secret),
        ]:
            l2.addWidget(txt(lbl, 12, muted))
            l2.addWidget(w)

        row2 = QHBoxLayout()
        b_dav_save = action("保存并同步", self._save_webdav)
        b_dav_save.setObjectName("primary")
        self.btn_pair_dav = action("生成手机扫码配对码", self._show_webdav_qr)
        self.btn_pair_dav.setEnabled(cfg.is_webdav_ready)
        row2.addWidget(b_dav_save)
        row2.addWidget(self.btn_pair_dav)
        l2.addLayout(row2)
        self.stack.addWidget(p2)

        self.status_lbl = txt("", 12, accent)
        self.status_lbl.setWordWrap(True)
        col.addWidget(self.status_lbl)

        self.tabs.setCurrentIndex({"offline": 0, "relay": 1, "webdav": 2}.get(cfg.mode, 0))

    def _save_offline(self) -> None:
        self.win.apply_sync_config(SyncConfig(mode="offline"))
        self.accept()

    def _relay_auth(self, register: bool) -> None:
        url = self.relay_url.text().strip()
        user = self.relay_user.text().strip()
        pw = self.relay_pass.text()
        if not url or not user or len(pw) < 6:
            self.status_lbl.setText("请填写服务地址、账号和至少 6 位同步口令")
            return
        try:
            client = RelaySyncClient(url)
            new_cfg = client.register(user, pw) if register else client.login(user, pw)
            self.win.db.mark_all_dirty()
            self.win.db.sync_cursor = 0
            self.win.apply_sync_config(new_cfg)
            self.btn_pair_relay.setEnabled(True)
            self.status_lbl.setText("已连接并启动 WebSocket 秒级实时同步，可立即点下方生成手机扫码配对码。")
        except Exception as ex:
            self.status_lbl.setText(f"连接失败：{ex}")

    def _show_relay_qr(self) -> None:
        cfg = self.win.sync_config
        if not cfg.is_relay_ready:
            return
        try:
            client = RelaySyncClient(cfg.server_url, cfg.access_token)
            qr_payload, ttl = client.create_pairing_qr(cfg)
            self._open_qr_popup(qr_payload, f"用手机端「日笺 v2 → 右上角云朵 → 扫码 1 秒配对」，单次有效（{ttl} 秒）")
        except Exception as ex:
            self.status_lbl.setText(f"生成配对码失败：{ex}")

    def _save_webdav(self) -> None:
        url = self.dav_url.text().strip()
        user = self.dav_user.text().strip()
        pw = self.dav_pass.text()
        sec = self.dav_secret.text()
        if not url or not user or not pw or len(sec) < 6:
            self.status_lbl.setText("请填写 WebDAV 地址、账号、应用密码及至少 6 位加密口令")
            return
        try:
            salt_b64 = b64u_encode(hashlib.sha256(f"daylist-webdav:{user.lower()}".encode("utf-8")).digest()[:16])
            keys = derive_keys(sec, salt_b64)
            WebDavE2EEClient(url, user, pw, keys.data_key).test_connection()
            new_cfg = SyncConfig(
                mode="webdav",
                webdav_url=url.rstrip("/") + "/",
                webdav_user=user,
                webdav_pass=pw,
                kdf_salt_b64=salt_b64,
                data_key_b64=b64u_encode(keys.data_key),
            )
            self.win.apply_sync_config(new_cfg)
            self.btn_pair_dav.setEnabled(True)
            self.status_lbl.setText("WebDAV 端到端加密同步已启用！")
        except Exception as ex:
            self.status_lbl.setText(f"WebDAV 测试失败：{ex}")

    def _show_webdav_qr(self) -> None:
        cfg = self.win.sync_config
        if not cfg.is_webdav_ready:
            return
        payload = json.dumps(
            {
                "v": 2,
                "mode": "webdav",
                "url": cfg.webdav_url,
                "user": cfg.webdav_user,
                "pass": cfg.webdav_pass,
                "data_key": cfg.data_key_b64,
            },
            separators=(",", ":"),
        )
        self._open_qr_popup(payload, "用手机端日笺扫描此二维码导入加密网盘同步配置")

    def _open_qr_popup(self, payload: str, subtitle: str) -> None:
        dlg = Sheet(self)
        dlg.setFixedWidth(320)
        box = QVBoxLayout(dlg)
        box.setContentsMargins(20, 18, 20, 18)
        box.setSpacing(10)
        box.addWidget(txt("手机扫码配对", 17, ink, True))
        lbl = QLabel()
        lbl.setAlignment(Qt.AlignCenter)
        lbl.setPixmap(render_qr_pixmap(payload, 240))
        box.addWidget(lbl)
        sub = txt(subtitle, 12, muted)
        sub.setWordWrap(True)
        box.addWidget(sub)
        ok = action("关闭", dlg.accept)
        ok.setObjectName("primary")
        box.addWidget(ok)
        dlg.exec()
        dlg.deleteLater()


def line_height(win: "BayV2") -> int:
    return max(35, win.rowfont + 20)


class Row(QWidget):
    def __init__(self, task: TaskRecord, win: "BayV2"):
        super().__init__()
        self.setFixedHeight(line_height(win))
        self.task = task
        self.win = win
        box = QToolButton(self)
        box.setGeometry(5, (self.height() - 18) // 2, 18, 18)
        box.setCursor(Qt.PointingHandCursor)
        box.setStyleSheet(
            "QToolButton{border:1.5px solid #8FAEBB;border-radius:9px;background:transparent}"
            "QToolButton:hover{border-color:#167B87;background:#DAF0F1}"
        )
        if task.is_done:
            box.setIcon(icon("tick", "white"))
            box.setIconSize(QSize(15, 15))
            box.setStyleSheet("QToolButton{border:0;border-radius:9px;background:#72A9AD} QToolButton:hover{background:#317E89}")
        elif task.priority:
            hue = {1: "#D35545", 5: "#DB912E", 9: "#508ECB"}.get(task.priority, "#8FAEBB")
            box.setStyleSheet(f"QToolButton{{border:2px solid {hue};border-radius:9px;background:#15{hue[1:]}}} QToolButton:hover{{background:#46{hue[1:]}}}")
        box.clicked.connect(lambda: win.complete_by_id(task.id))

        title = task.title.replace("\n", " ")
        self.title = txt(title, win.rowfont)
        self.title.setParent(self)
        self.full = title
        if task.pinned and not task.is_done:
            self.title.setFont(font(win.rowfont, True))
            self.title.setStyleSheet("color:#126E78;background:transparent")

        due = task.due_local_datetime()
        stamp = ""
        if due:
            stamp = due.strftime("%m/%d" if due.year == date.today().year else "%Y/%m/%d")
            if task.due_type == "datetime":
                stamp += due.strftime("  %H:%M")
        self.when = txt(stamp, min(14, max(12, win.rowfont - 1)), hot if due and due < datetime.now() and not task.is_done else muted, True)
        self.when.setParent(self)
        self.when.setAlignment(Qt.AlignRight | Qt.AlignVCenter)
        if task.is_done:
            f = self.title.font()
            f.setStrikeOut(True)
            self.title.setFont(f)
            for l in (self.title, self.when):
                l.setStyleSheet("color:rgba(40,70,87,142);background:transparent")
        self.rep = QLabel(self)
        if task.rrule:
            self.rep.setPixmap(icon("loop", muted).pixmap(14, 14))
        self.setCursor(Qt.PointingHandCursor)

    def mouseReleaseEvent(self, e):
        if e.button() == Qt.LeftButton and self.rect().contains(e.position().toPoint()):
            self.win.open_details(self.task.id)

    def resizeEvent(self, e):
        w = self.width()
        reserve = self.when.sizeHint().width() + 30 if self.when.text() else 0
        self.when.setGeometry(w - reserve + 18, 0, max(0, reserve - 23), self.height())
        self.rep.setGeometry(w - reserve, 0, 16, self.height())
        self.title.setGeometry(36, 0, w - 42 - reserve, self.height())
        self.title.setText(self.title.fontMetrics().elidedText(self.full, Qt.ElideRight, self.title.width()))

    def paintEvent(self, e):
        p = QPainter(self)
        p.setRenderHint(QPainter.Antialiasing)
        if self.underMouse():
            p.setPen(Qt.NoPen)
            p.setBrush(QColor("#EFF6F8"))
            p.drawRoundedRect(self.rect(), 8, 8)
        p.setPen(stroke("#E9EFF1", 0.85))
        p.drawLine(36, self.height() - 1, self.width() - 5, self.height() - 1)


class History(QWidget):
    """Virtualized completed history list for smooth scrolling with 500+ items."""

    def __init__(self, items: list[TaskRecord], win: "BayV2"):
        super().__init__()
        self.items = items
        self.win = win
        self.visible_rows: dict[int, Row] = {}
        self.step = line_height(win)
        self.setFixedHeight(self.step * len(items))
        win.scroll.verticalScrollBar().valueChanged.connect(self.refresh_rows)
        win.scroll.verticalScrollBar().rangeChanged.connect(self.refresh_rows)

    def showEvent(self, e):
        QTimer.singleShot(0, self, self.refresh_rows)

    def resizeEvent(self, e):
        self.refresh_rows()

    def refresh_rows(self, *_):
        if not self.isVisible() or self.parentWidget() is not self.win.scroll.widget():
            return
        viewport = self.win.scroll.viewport()
        y = -self.mapTo(viewport, QPoint(0, 0)).y()
        needed = set(range(max(0, y // self.step - 3), min(len(self.items), (y + viewport.height()) // self.step + 4)))
        for i in set(self.visible_rows) - needed:
            node = self.visible_rows.pop(i)
            node.hide()
            node.deleteLater()
        for i in sorted(needed):
            if i not in self.visible_rows:
                node = Row(self.items[i], self.win)
                node.setParent(self)
                self.visible_rows[i] = node
            node = self.visible_rows[i]
            node.setGeometry(0, self.step * i, self.width(), self.step)
            node.show()


class BayV2(QWidget):
    remote_updated = Signal()
    status_updated = Signal(str, bool, bool)

    def __init__(self, base_dir: pathlib.Path, demo_mode: bool = False):
        super().__init__(None, Qt.Tool | Qt.FramelessWindowHint)
        self.base = base_dir
        self.demo = demo_mode
        self.db = LocalDB(base_dir / "daylist_v2.db")
        self.pref = load_settings(base_dir / "bay_v2.json", demo_mode)
        self.sync_config = SyncConfig.from_dict(load_secret_json(base_dir / "sync_secret.dpapi"))
        self.rowfont = self.pref["size"]
        self.visible_count = 0
        self.history_open = False
        self.msg = "本机离线"
        self.err = False
        self.seen: set[tuple[str, int]] = set()
        self.snoozes: dict[tuple[str, int], datetime] = {}
        self.popups: dict[tuple[str, int], ReminderToast] = {}
        self.recent_undo: TaskRecord | None = None
        self.found = None
        self.drag_edge = None
        self.docked = False
        self.quitting = False
        self.woken = False
        self.tray: QSystemTrayIcon | None = None
        self.paper: Paper | None = None

        self.setWindowTitle("日笺 · 海湾 v2")
        self.setWindowIcon(build_app_icon())
        self.resize(self.pref["width"], self.pref["height"])
        self.setMouseTracking(True)
        self.setAttribute(Qt.WA_TranslucentBackground)

        self.save_pos_timer = QTimer(self)
        self.save_pos_timer.setSingleShot(True)
        self.save_pos_timer.timeout.connect(self.save_pos)
        self.front_timer = QTimer(self)
        self.front_timer.setSingleShot(True)
        self.front_timer.timeout.connect(self.drop_front)
        self.wake_timer = QTimer(self)
        self.wake_timer.setSingleShot(True)
        self.wake_timer.timeout.connect(self.restore_window)

        QShortcut(QKeySequence("Ctrl+,"), self).activated.connect(self.open_prefs)

        self.refresh = tool(self, 258, 10, "sync", "立即同步", lambda: self.engine.sync_async())
        self.more = tool(self, 292, 10, "more", "更多选项", self.menu)
        self.exitbtn = tool(self, 326, 10, "close", "收起到系统托盘，保持提醒和实时同步", self.close)

        self.scroll = QScrollArea(self)
        self.scroll.setWidgetResizable(True)
        self.scroll.setHorizontalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
        self.scroll.setFrameShape(QFrame.NoFrame)
        self.scroll.setStyleSheet(
            "QScrollArea,QScrollArea>QWidget>QWidget{background:transparent;border:none}"
            "QScrollBar:vertical{width:4px;background:transparent}"
            "QScrollBar::handle:vertical{background:#C6D9DF;border-radius:2px;min-height:24px}"
            "QScrollBar::add-line:vertical,QScrollBar::sub-line:vertical{height:0px}"
        )

        self.entry = QLineEdit(self)
        self.entry.setStyleSheet("border:0;background:transparent;color:#18354C;")
        self.entry.setFont(font(14))
        self.entry.returnPressed.connect(self.add_quick)
        self.entry.textChanged.connect(self.preview_date)

        self.date_hint = QPushButton(self)
        self.date_hint.setFont(font(12))
        self.date_hint.clicked.connect(self.timed)
        self.drop_date = QPushButton("×", self)
        self.drop_date.clicked.connect(self.ignore_date)
        self.drop_date.setStyleSheet("padding:0;color:#365965;border:0;background:#E4F2F3;border-radius:8px")

        self.undo_button = QPushButton("已完成  ·  撤销", self)
        self.undo_button.setFont(font(12))
        self.undo_button.hide()
        self.undo_button.setStyleSheet("QPushButton{background:#146C80;color:white;border:none;border-radius:10px} QPushButton:hover{background:#0F5666}")
        self.undo_button.clicked.connect(self.undo_complete)
        self.undo_timer = QTimer(self)
        self.undo_timer.setSingleShot(True)
        self.undo_timer.timeout.connect(self._clear_undo)

        self.tip = QLabel(self)
        self.tip.setAlignment(Qt.AlignCenter)
        self.tip.setFont(font(12))
        self.tip.hide()
        self.tip.setStyleSheet("background:#18354C;color:white;border-radius:9px")
        self.tip_timer = QTimer(self)
        self.tip_timer.setSingleShot(True)
        self.tip_timer.timeout.connect(self.tip.hide)

        self.clock = tool(self, 278, 474, "time", "设置时间和重复", self.timed)
        self.send = tool(self, 314, 474, "send", "添加待办", self.add_quick, True)

        self.remote_updated.connect(self._on_remote_updated)
        self.status_updated.connect(self._on_status_updated)

        self.engine = SyncEngine(
            db=self.db,
            config=self.sync_config,
            on_tasks_updated=lambda: self.remote_updated.emit(),
            on_status=lambda m, e, ws: self.status_updated.emit(m, e, ws),
        )
        if self.sync_config.is_relay_ready:
            self.engine.start_realtime()
            self.engine.sync_async()
        elif self.sync_config.is_webdav_ready:
            self.engine.sync_async()

        self.alarm_timer = QTimer(self)
        self.alarm_timer.timeout.connect(self.alarm)
        self.alarm_timer.start(3000)

        self.sync_timer = QTimer(self)
        self.sync_timer.timeout.connect(self._periodic_tick)
        self.sync_timer.start(self.pref["interval"] * 1000)

        self.layout_for(self.pref)
        pos = read_json(self.base / "bay_v2_pos.json") if self.pref["remember"] else {}
        screen = QApplication.primaryScreen()
        loc = QPoint(screen.availableGeometry().right() - self.width() - 29, 64) if screen else QPoint(100, 100)
        if all(type(pos.get(k)) is int and abs(pos[k]) < 100000 for k in ("x", "y")):
            loc = QPoint(pos["x"], pos["y"])
        self.clamp(loc)

    def _periodic_tick(self) -> None:
        if getattr(self, "draw_date", None) != date.today():
            self.draw()
        if self.sync_config.mode != "offline":
            self.engine.sync_async()

    def feedback(self, msg: str) -> None:
        self.tip.setText(msg)
        self.tip.show()
        self.tip.raise_()
        self.tip_timer.start(4000)

    def apply_sync_config(self, cfg: SyncConfig) -> None:
        self.sync_config = cfg
        save_secret_json(self.base / "sync_secret.dpapi", cfg.to_dict())
        self.engine.update_config(cfg)

    def _on_remote_updated(self) -> None:
        self.draw()
        self._prune_popups()

    def _on_status_updated(self, msg: str, is_err: bool, _ws: bool) -> None:
        self.msg = msg
        self.err = is_err
        self.update()

    def layout_for(self, d: dict) -> None:
        screen = self.screen() or QApplication.primaryScreen()
        max_h = screen.availableGeometry().height() - 12 if screen else 900
        self.resize(d["width"], min(d["height"], max_h))
        self.setWindowOpacity(d["opacity"] / 100.0)
        self.arrange()
        self.rowfont = d["size"]
        self.draw()

    def clamp(self, pos: QPoint) -> None:
        screen = QApplication.screenAt(pos) or QApplication.primaryScreen()
        if not screen:
            return
        r = screen.availableGeometry()
        self.move(max(r.left(), min(pos.x(), r.right() - self.width() + 1)), max(r.top(), min(pos.y(), r.bottom() - self.height() + 1)))

    def save_pos(self) -> None:
        try:
            write_json(self.base / "bay_v2_pos.json", {"x": self.x(), "y": self.y()} if self.pref["remember"] else {})
        except OSError:
            pass

    def draw(self) -> None:
        offset = self.scroll.verticalScrollBar().value()
        tasks = self.db.list_active()
        today = date.today()
        self.draw_date = today
        monday = today - timedelta(days=today.weekday())
        shown = [t for t in tasks if not self.pref["hide"] or t.due_local_datetime() is not None]
        self.visible_count = sum(not t.is_done for t in shown)

        this_week, todo, finished = [], [], []
        for t in shown:
            if t.is_done:
                finished.append(t)
                continue
            d = t.due_local_datetime()
            if self.pref["group"] and d and 0 <= (d.date() - monday).days < 7:
                this_week.append(t)
            else:
                todo.append(t)

        for bucket in (this_week, todo):
            if self.pref["order"] == 1:
                bucket.sort(key=lambda x: x.due_local_datetime() or datetime.min, reverse=True)
            elif self.pref["order"] == 2:
                bucket.sort(key=lambda x: x.title.casefold())
            else:
                bucket.sort(key=lambda x: x.due_local_datetime() or datetime.max)
            bucket.sort(key=lambda x: not x.pinned)
        finished.sort(key=lambda x: x.completed_millis or 0, reverse=True)

        host = QWidget()
        host.setStyleSheet("background:transparent")
        col = QVBoxLayout(host)
        col.setSpacing(0)
        col.setContentsMargins(0, 0, 0, 0)

        groups = [(k, v) for k, v in [("本周", this_week), ("未完成", todo)] if v]
        for idx, (k, items) in enumerate(groups):
            if idx:
                col.addSpacing(7)
            line = QHBoxLayout()
            line.setContentsMargins(5, 2, 5, 2)
            line.addWidget(txt(k, 14, accent, True))
            line.addSpacing(8)
            line.addWidget(txt(str(len(items)), 12, muted))
            line.addStretch()
            col.addLayout(line)
            for item in items:
                col.addWidget(Row(item, self))

        if finished:
            col.addSpacing(7)
            toggle = action(("▾  收起已完成" if self.history_open else "▸  查看已完成") + f"   {len(finished)}", self._toggle_history)
            toggle.setObjectName("historyToggle")
            toggle.setFixedHeight(30)
            toggle.setStyleSheet("QPushButton{border:none;background:transparent;text-align:left;color:#526F80;padding:2px 5px} QPushButton:hover{background:#E9F3F5;border-radius:7px}")
            col.addWidget(toggle)
            if self.history_open:
                if len(finished) > 40:
                    col.addWidget(History(finished, self))
                else:
                    for item in finished:
                        col.addWidget(Row(item, self))

        if not shown:
            col.addStretch()
            lbl = txt("已隐藏未定时间的任务" if tasks else "还没有待办", 16, ink, True)
            lbl.setAlignment(Qt.AlignCenter)
            col.addWidget(lbl)
        col.addStretch()

        old = self.scroll.takeWidget()
        if old:
            old.hide()
            old.deleteLater()
        self.scroll.setWidget(host)
        QTimer.singleShot(0, lambda: self.scroll.verticalScrollBar().setValue(offset))
        self.update()

    def _toggle_history(self) -> None:
        self.history_open = not self.history_open
        self.draw()

    def preview_date(self) -> None:
        self.found = recognize(self.entry.text())
        self.arrange()

    def ignore_date(self) -> None:
        self.found = None
        self.arrange()
        self.entry.setFocus()

    def add_quick(self) -> None:
        raw = self.entry.text().strip()
        if not raw:
            self.entry.setFocus()
            return
        if self.found:
            fresh = recognize(raw)
            if fresh and fresh.manual:
                self.timed()
                return
            if fresh and fresh.due != self.found.due:
                self.preview_date()
                self.feedback("时间已变化，请核对后再保存")
                return
        due = self.found.due if self.found else None
        self.db.create(raw, due=due)
        self.entry.clear()
        self.found = None
        self.arrange()
        self.draw()
        self.engine.sync_async()

    def timed(self) -> None:
        redock = self.docked
        if redock:
            self.pin()
        w = Sheet(self)
        w.setWindowTitle("安排时间")
        w.setFixedWidth(344)
        col = QVBoxLayout(w)
        col.setContentsMargins(20, 15, 20, 16)
        col.setSpacing(9)
        head = QHBoxLayout()
        head.addWidget(txt("安排时间", 16, ink, True))
        head.addStretch()
        close_btn = action("×", w.reject)
        close_btn.setFixedSize(28, 28)
        head.addWidget(close_btn)
        col.addLayout(head)

        title = QPlainTextEdit()
        title.setPlainText(self.entry.text())
        title.setFixedHeight(60)
        col.addWidget(title)
        hint = txt("", 12, accent)
        hint.setWordWrap(True)
        col.addWidget(hint)

        init_val = (self.found.due if self.found else None) or (date.today() if self.found else (datetime.now() + timedelta(hours=1)).replace(second=0, microsecond=0))
        picker = Picker(init_val, clear=False)
        col.addWidget(picker)

        row = QHBoxLayout()
        rep = Choice()
        rep.setFixedWidth(107)
        rep.addItems(["不重复", "每天", "每周", "每月"])
        ok = action("添加事项")
        ok.setObjectName("primary")
        ok.setFixedHeight(34)
        row.addWidget(rep)
        row.addStretch()
        row.addWidget(ok)
        col.addLayout(row)

        def show_date(x):
            only = type(x) is date
            hint.setText(x.strftime("%Y-%m-%d   仅日期 · 不提醒" if only else "%Y-%m-%d   %H:%M"))
            if only:
                rep.setCurrentIndex(0)
            rep.setEnabled(not only)

        def fill(match):
            if match and match.due:
                picker.load(match.due)
            show_date(picker.value())
            if match and match.manual:
                hint.setText(match.label)

        fill(self.found)
        picker.changed.connect(show_date)
        title.textChanged.connect(lambda: fill(recognize(title.toPlainText())))

        def do_add():
            d = picker.value()
            s = title.toPlainText().strip()
            if not s:
                title.setFocus()
                hint.setText("请填写事项内容")
                return
            if isinstance(d, datetime) and d <= datetime.now():
                hint.setText("请选择未来的提醒时间")
                return
            freq = [None, "DAILY", "WEEKLY", "MONTHLY"][rep.currentIndex()]
            self.db.create(s, due=d, freq=freq if isinstance(d, datetime) else None)
            self.entry.clear()
            self.found = None
            self.arrange()
            self.draw()
            self.engine.sync_async()
            w.accept()

        ok.clicked.connect(do_add)
        w.adjustSize()
        area = (self.screen() or QApplication.primaryScreen()).availableGeometry()
        w.move(max(area.left(), min(self.x(), area.right() - w.width() - 6)), max(area.top(), min(self.y(), area.bottom() - w.height() - 6)))
        w.exec()
        w.deleteLater()
        if redock and not self.docked:
            self.pin()

    def open_details(self, task_id: str) -> None:
        task = self.db.get(task_id)
        if not task:
            return
        redock = self.docked
        if redock:
            self.pin()

        w = Paper(self)
        self.paper = w
        w.setWindowTitle("事项详情")
        w.setMinimumSize(408, 428)
        area = (self.screen() or QApplication.primaryScreen()).availableGeometry()
        w.resize(min(488, area.width() - 40), min(545 if task.body else 452, area.height() - 60))
        w.move(max(area.left(), min(self.x(), area.right() - w.width() - 12)), max(area.top() + 12, min(self.y() + 42, area.bottom() - w.height() - 10)))

        col = QVBoxLayout(w)
        col.setContentsMargins(25, 19, 25, 16)
        col.setSpacing(0)

        status_row = QHBoxLayout()
        status_row.setSpacing(8)
        dot = QLabel()
        dot.setFixedSize(9, 9)
        dot.setStyleSheet("border-radius:4px;background:" + ("#80A0A9" if task.is_done else "#188A82"))
        status_row.addWidget(dot)
        status_row.addWidget(txt("已完成" if task.is_done else "待办", 14, accent, True))
        status_row.addStretch()
        col.addLayout(status_row)
        col.addSpacing(9)

        meta = QHBoxLayout()
        meta.setSpacing(7)
        clk = QLabel()
        clk.setPixmap(icon("time", muted).pixmap(16, 16))
        meta.addWidget(clk)
        schedule = QPushButton()
        schedule.setAutoDefault(False)
        schedule.setStyleSheet("QPushButton{padding:1px 3px;color:#26566B;font-size:13px} QPushButton:hover{background:#CEE6ED}")
        meta.addWidget(schedule)
        meta.addStretch()
        col.addLayout(meta)
        col.addSpacing(28)

        title = QPlainTextEdit(task.title)
        body = QPlainTextEdit(task.body)
        for field, sz, bld in [(title, 21, True), (body, 15, False)]:
            field.setTabChangesFocus(True)
            field.document().setDocumentMargin(0)
            field.setHorizontalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
            field.setFont(font(sz, bld))
            field.viewport().setAutoFillBackground(False)
        col.addWidget(title)

        def fit_title(*_):
            lines = min(3, max(1, title.document().lineCount()))
            title.setFixedHeight(title.fontMetrics().lineSpacing() * lines + 6)

        title.document().documentLayout().documentSizeChanged.connect(fit_title)
        fit_title()
        col.addSpacing(8)

        bar = QHBoxLayout()
        bar.setSpacing(7)
        bar.setAlignment(Qt.AlignLeft | Qt.AlignVCenter)
        remind = QComboBox()
        rank = QComboBox()
        pin_btn = QPushButton()
        pin_btn.setCheckable(True)
        pin_btn.setAutoDefault(False)
        rep_box = QComboBox()
        chip_css = (
            "QComboBox,QPushButton{background:#EAF3F5;color:#245B6B;border:0;border-radius:8px;padding:3px 9px}"
            "QComboBox::drop-down{border:none;width:0px}"
            "QComboBox:hover,QPushButton:hover{background:#DCEEEF}"
            "QPushButton:checked{background:#146C80;color:white}"
            "QComboBox:disabled{color:#69818A}"
            "QComboBox QAbstractItemView{color:#18354C;background:white;selection-background-color:#D6E8EC;selection-color:#18354C}"
        )
        for widget in (remind, rank, pin_btn, rep_box):
            widget.setFixedHeight(31)
            widget.setFont(font(13))
            widget.setStyleSheet(chip_css)
            bar.addWidget(widget)
        bar.addStretch()
        col.addLayout(bar)
        col.addSpacing(14)

        for lbl, val in [("不提醒", None), ("到点提醒", 0), ("提前 5 分钟", 5), ("提前 10 分钟", 10), ("提前 15 分钟", 15), ("提前 30 分钟", 30), ("提前 1 小时", 60), ("提前 2 小时", 120), ("提前 1 天", 1440)]:
            remind.addItem(lbl + "  ▾", val)
        for lbl, val in [("无优先级", 0), ("高优先级", 1), ("中优先级", 5), ("低优先级", 9)]:
            rank.addItem(lbl + "  ▾", val)
        for lbl, val in [("不重复", None), ("每天", "FREQ=DAILY"), ("每周", "FREQ=WEEKLY"), ("每月", "FREQ=MONTHLY")]:
            rep_box.addItem(lbl + "  ▾", val)

        rank.setCurrentIndex(max(0, rank.findData(task.priority)))
        pin_btn.setChecked(task.pinned)
        rep_box.setCurrentIndex(max(0, rep_box.findData(task.rrule)))
        eff_lead = task.effective_lead(self.pref["lead"])
        remind.setCurrentIndex(0 if eff_lead is None else max(0, remind.findData(eff_lead)))

        when = task.due_value()
        cur_rrule = task.rrule

        def refresh_controls():
            stamp = "添加日期和时间"
            if when:
                stamp = (f"{when.year}年" if when.year != date.today().year else "") + f"{when.month}月{when.day}日  周" + "一二三四五六日"[when.weekday()]
                stamp += when.strftime("   %H:%M") if isinstance(when, datetime) else "   添加时间"
            schedule.setText(stamp + "  ▾")
            pin_btn.setText("已置顶" if pin_btn.isChecked() else "置顶")
            remind.setEnabled(isinstance(when, datetime))
            rep_box.setEnabled(isinstance(when, datetime))

        refresh_controls()
        col.addSpacing(13)
        note = QHBoxLayout()
        note.setSpacing(10)
        note.addWidget(txt("详细内容", 12, muted, True))
        rule = QFrame()
        rule.setFixedHeight(1)
        rule.setStyleSheet("background:#DFEBEF")
        note.addWidget(rule, 1)
        col.addLayout(note)
        col.addSpacing(12)
        col.addWidget(body, 1)
        col.addSpacing(22)

        initial = (title.toPlainText(), body.toPlainText())
        buttons = QHBoxLayout()
        buttons.setSpacing(8)
        clip = QPushButton("复制正文", w)
        clip.setObjectName("copy")
        clip.setFont(font(13))

        def copy_text():
            QApplication.clipboard().setText(body.toPlainText())
            clip.setText("已复制")
            QTimer.singleShot(1400, w, lambda: clip.setText("复制正文"))

        clip.clicked.connect(copy_text)

        def toggle_copy():
            clip.setVisible(bool(body.toPlainText().strip()))

        body.textChanged.connect(toggle_copy)
        buttons.addWidget(clip)
        buttons.addStretch()
        state = txt("", 12, muted)
        buttons.addWidget(state)
        remove = QPushButton("删除")
        remove.setAutoDefault(False)
        remove.setStyleSheet("QPushButton{color:#AF5143;padding:6px 10px} QPushButton:hover{background:#FDEBE6}")
        for b in (remove, clip, pin_btn, schedule, rank, remind, rep_box):
            b.setCursor(Qt.PointingHandCursor)
        buttons.addWidget(remove)
        col.addLayout(buttons)
        # Keep toggle_copy() strictly AFTER buttons are parented inside the dialog layout!
        toggle_copy()

        delta: dict = {}
        timer = QTimer(w)
        timer.setSingleShot(True)

        def flush():
            nonlocal initial
            timer.stop()
            a, b = title.toPlainText(), body.toPlainText()
            if not delta and (a, b) == initial:
                return
            if not a.strip():
                a = initial[0] or "未命名事项"
                state.setText("标题为空，保留原标题")
                if not delta and b == initial[1]:
                    return
            try:
                self.db.update(task.id, title=a, body=b, **delta)
            except ValueError as ex:
                state.setText(str(ex))
                return
            delta.clear()
            initial = (a, b)
            state.setText("已保存")
            self.draw()
            self._prune_popups()
            self.engine.sync_async()

        def dirty(*_):
            state.setText("编辑中")
            timer.start(550)

        def change(**kwargs):
            delta.update(kwargs)
            refresh_controls()
            dirty()

        def apply_due(x):
            nonlocal when
            if cur_rrule and not isinstance(x, datetime):
                state.setText("重复任务需保留时间")
                return
            if when == x:
                return
            before = when
            when = x
            if not isinstance(x, datetime):
                remind.setCurrentIndex(0)
                change(due=x, lead_minutes=None)
            elif not isinstance(before, datetime):
                n = self.pref["lead"]
                remind.setCurrentIndex(max(0, remind.findData(n)))
                change(due=x, lead_minutes=n)
            else:
                change(due=x)

        def open_dates():
            pop = Sheet(w, True)
            box = QVBoxLayout(pop)
            box.setContentsMargins(17, 15, 17, 16)
            picker = Picker(when, True, bool(cur_rrule))
            box.addWidget(picker)

            def selected(x):
                apply_due(x)
                if x is None:
                    pop.accept()

            picker.changed.connect(selected)
            pop.adjustSize()
            p0 = schedule.mapToGlobal(QPoint(0, schedule.height() + 4))
            pop.move(max(area.left(), min(p0.x(), area.right() - pop.width())), max(area.top(), min(p0.y(), area.bottom() - pop.height())))
            pop.exec()
            pop.deleteLater()

        recognized = {title: None, body: None}

        def infer(field):
            dirty()
            result = recognize(field.toPlainText())
            prev = recognized[field]
            recognized[field] = result
            if result and prev and prev.due == result.due and not prev.manual:
                return
            if result and not result.manual:
                if field is body and type(result.due) is date and isinstance(when, datetime):
                    return
                apply_due(result.due)
            elif result and result.manual:
                state.setText("请核对时间")

        def on_repeat(_):
            nonlocal cur_rrule
            cur_rrule = rep_box.currentData()
            change(rrule=cur_rrule)

        schedule.clicked.connect(open_dates)
        pin_btn.clicked.connect(lambda v: change(pinned=v))
        rank.activated.connect(lambda _: change(priority=rank.currentData()))
        remind.activated.connect(lambda _: change(lead_minutes=remind.currentData()))
        rep_box.activated.connect(on_repeat)
        timer.timeout.connect(flush)
        title.textChanged.connect(lambda: infer(title))
        body.textChanged.connect(lambda: infer(body))

        def do_delete():
            if not confirm_remove(w, title.toPlainText(), bool(cur_rrule)):
                return
            timer.stop()
            w.setProperty("removed", True)
            self.db.soft_delete(task.id)
            self._prune_popups()
            self.draw()
            self.engine.sync_async()
            w.accept()

        remove.clicked.connect(do_delete)

        def on_close(*_):
            if not w.property("removed") and (timer.isActive() or delta or (title.toPlainText(), body.toPlainText()) != initial):
                flush()
            self.paper = None

        w.finished.connect(on_close)
        QShortcut(QKeySequence("Ctrl+Return"), w).activated.connect(w.accept)
        body.setFocus()
        w.exec()
        w.deleteLater()
        if redock and not self.docked:
            self.pin()

    def complete_by_id(self, task_id: str) -> None:
        prev, _ = self.db.toggle_complete(task_id)
        if not prev.is_done:
            self.recent_undo = prev
            self.undo_button.show()
            self.undo_timer.start(6500)
        self._prune_popups()
        self.draw()
        self.engine.sync_async()

    def undo_complete(self) -> None:
        if not self.recent_undo:
            return
        self.db.undo_to(self.recent_undo)
        self._clear_undo()
        self.draw()
        self.engine.sync_async()

    def _clear_undo(self) -> None:
        self.recent_undo = None
        self.undo_button.hide()
        self.undo_timer.stop()

    def place_popups(self) -> None:
        screen = QApplication.primaryScreen()
        if not screen:
            return
        area = screen.availableGeometry()
        y = area.bottom() - 15
        for card in list(self.popups.values()):
            card.adjustSize()
            h = card.height()
            x = area.right() - card.width() - 15
            y -= h
            card.move(max(area.left() + 8, x), max(area.top() + 8, y))
            y -= 10

    def _prune_popups(self) -> None:
        active = {(t.id, t.due_millis) for t in self.db.list_active() if not t.is_done and t.due_millis}
        self.seen.intersection_update(active)
        self.snoozes = {k: v for k, v in self.snoozes.items() if k in active}
        for k, card in list(self.popups.items()):
            if k not in active:
                card.close()

    def alarm(self) -> None:
        now = datetime.now()
        for t in self.db.list_active():
            if t.is_done or t.due_type != "datetime" or t.due_millis is None:
                continue
            lead = t.effective_lead(self.pref["lead"])
            if lead is None:
                continue
            due = t.due_local_datetime()
            if not due:
                continue
            key = (t.id, t.due_millis)
            if key in self.popups:
                continue
            if key in self.snoozes:
                if now < self.snoozes[key]:
                    continue
                del self.snoozes[key]
            elif key in self.seen or not due - timedelta(minutes=lead) <= now < due + timedelta(minutes=10):
                continue
            self.seen.add(key)
            if self.pref["sound"]:
                QApplication.beep()
            card = ReminderToast(self, key, t, due, self.pref["snooze"])
            self.popups[key] = card
            self.place_popups()
            card.show()

    def menu(self) -> None:
        m = QMenu(self)
        m.addAction("多端同步与扫码配对", self.open_sync_dialog)
        m.addAction("设置", self.open_prefs)
        m.addSeparator()
        m.addAction("切回浮窗" if self.docked else "置于桌面底层", self.pin)
        m.addAction("打开数据目录", lambda: (self.base.mkdir(exist_ok=True, parents=True), os.startfile(str(self.base))))
        m.addSeparator()
        m.addAction("退出日笺", self.exit_app)
        m.exec(self.more.mapToGlobal(QPoint(-92, 33)))

    def open_sync_dialog(self) -> None:
        dlg = SyncDialog(self)
        dlg.exec()
        dlg.deleteLater()

    def open_prefs(self) -> None:
        self.front_timer.stop()
        self.drop_front()
        was = self.docked
        if was:
            self.pin()
        where = self.pos()

        def save_cb(d: dict) -> bool:
            old = self.pref
            try:
                if d["startup"] != old["startup"]:
                    set_startup(d["startup"], self.demo)
                write_json(self.base / "bay_v2.json", d)
            except OSError:
                QMessageBox.warning(self, "日笺", "无法保存设置，请检查权限。")
                return False
            self.pref = d
            return True

        dlg = PrefsDialog(self, DEFAULTS, save_cb)
        dlg.adjustSize()
        accepted = dlg.exec() == QDialog.Accepted
        self.layout_for(self.pref)
        self.clamp(where)
        self.sync_timer.setInterval(self.pref["interval"] * 1000)
        if accepted:
            self.save_pos()
        if was and not self.docked:
            self.pin()

    def setup_tray(self) -> None:
        QApplication.setQuitOnLastWindowClosed(False)
        self.tray = QSystemTrayIcon(self.windowIcon(), self)
        self.tray.setToolTip(f"日笺 · 海湾 v{APP_VERSION}")
        tm = QMenu()
        tm.setFont(font(14))
        tm.addAction("显示日笺", self.request_wake)
        tm.addAction("多端同步与扫码配对", self.open_sync_dialog)
        tm.addAction("立即同步", lambda: self.engine.sync_async())
        tm.addAction("设置", lambda: (self.restore_window(), self.open_prefs()))
        tm.addSeparator()
        tm.addAction("退出日笺", self.exit_app)
        self.tray.setContextMenu(tm)
        self.tray.activated.connect(lambda r: self.request_wake() if r in (QSystemTrayIcon.Trigger, QSystemTrayIcon.DoubleClick) else None)
        self.tray.show()

    def request_wake(self) -> None:
        if not self.quitting:
            self.woken = True
            self.wake_timer.start(0)

    def drop_front(self) -> None:
        if self.isVisible() and not self.docked and not self.isMinimized() and sys.platform == "win32":
            ctypes.windll.user32.SetWindowPos(int(self.winId()), -2, 0, 0, 0, 0, 0x13)

    def restore_window(self) -> None:
        if self.quitting:
            return
        self.wake_timer.stop()
        self.woken = True
        dialog = QApplication.activeModalWidget()
        if dialog is not None:
            dialog.showNormal()
            dialog.raise_()
            dialog.activateWindow()
            return
        if self.docked:
            self.pin()
        pos = self.pos()
        if self.isMinimized() or not self.isVisible():
            self.showNormal()
        self.clamp(pos)
        self.raise_()
        self.activateWindow()
        if sys.platform == "win32":
            u = ctypes.windll.user32
            h = int(self.winId())
            if u.IsIconic(h):
                u.ShowWindow(h, 9)
            u.SetWindowPos(h, -1, 0, 0, 0, 0, 0x43)
            u.SetForegroundWindow(h)
            self.front_timer.start(350)
        self.update()
        if self.sync_config.mode != "offline":
            self.engine.sync_async()

    def pin(self) -> None:
        self.woken = True
        if not self.docked:
            self.front_timer.stop()
            self.drop_front()
            self.save_pos()
            self.docked = True
            self.lower()
        else:
            self.docked = False
            if self.isVisible() and not self.quitting:
                self.raise_()
            self.save_pos()

    def changeEvent(self, event):
        super().changeEvent(event)
        if event.type() == QEvent.ActivationChange and getattr(self, "docked", False) and self.isActiveWindow():
            QTimer.singleShot(0, self, lambda: self.lower() if self.docked and not QApplication.activeModalWidget() else None)

    def start_visible(self) -> None:
        if self.woken or self.quitting or QApplication.activeModalWidget():
            return
        if self.pref["dock"]:
            self.showNormal()
            self.pin()
        else:
            self.restore_window()

    def exit_app(self) -> None:
        if self.paper:
            self.paper.close()
        self.quitting = True
        self.engine.stop_realtime()
        for card in list(self.popups.values()):
            card.close()
        if self.tray:
            self.tray.hide()
        self.db.close()
        QApplication.quit()

    def closeEvent(self, e):
        if not self.quitting and self.tray and QSystemTrayIcon.isSystemTrayAvailable() and self.tray.isVisible():
            e.ignore()
            self.save_pos()
            self.hide()
            return
        self.save_pos()
        self.engine.stop_realtime()
        e.accept()

    def edge_at(self, p):
        x, y = p.x(), p.y()
        h = -1 if x < 9 else 1 if x >= self.width() - 9 else 0
        v = -1 if y < 9 else 1 if y >= self.height() - 9 else 0
        if min(x, self.width() - x) < 17 and min(y, self.height() - y) < 17:
            h = -1 if x < 17 else 1
            v = -1 if y < 17 else 1
        return h, v

    def mouseMoveEvent(self, e):
        if not self.drag_edge:
            h, v = self.edge_at(e.position())
            self.setCursor((Qt.SizeFDiagCursor if h == v else Qt.SizeBDiagCursor) if h and v else Qt.SizeHorCursor if h else Qt.SizeVerCursor if v else Qt.ArrowCursor)
            return
        h, v, start, g, area = self.drag_edge
        delta = e.globalPosition().toPoint() - start
        mw = area.right() - g.left() + 1 if h > 0 else g.right() - area.left() + 1
        mh = area.bottom() - g.top() + 1 if v > 0 else g.bottom() - area.top() + 1
        w = max(340, min(560, mw, g.width() + h * delta.x())) if h else g.width()
        height = max(420, min(900, mh, g.height() + v * delta.y())) if v else g.height()
        self.setGeometry(g.x() + (g.width() - w if h < 0 else 0), g.y() + (g.height() - height if v < 0 else 0), w, height)

    def mouseReleaseEvent(self, e):
        if self.drag_edge and e.button() == Qt.LeftButton:
            self.drag_edge = None
            self.pref.update(width=self.width(), height=self.height())
            try:
                write_json(self.base / "bay_v2.json", self.pref)
            except OSError:
                pass
            self.save_pos()
            self.unsetCursor()

    def mousePressEvent(self, e):
        h, v = self.edge_at(e.position())
        if (h or v) and e.button() == Qt.LeftButton:
            self.drag_edge = (h, v, e.globalPosition().toPoint(), self.geometry(), (self.screen() or QApplication.primaryScreen()).availableGeometry())
            return
        if e.position().y() < 150 and not self.docked and e.button() == Qt.LeftButton:
            self.windowHandle().startSystemMove()

    def moveEvent(self, e):
        if hasattr(self, "save_pos_timer") and self.isVisible() and not self.docked:
            self.save_pos_timer.start(500)

    def arrange(self) -> None:
        w, h = self.width(), self.height()
        self.refresh.move(w - 114, 10)
        self.more.move(w - 80, 10)
        self.exitbtn.move(w - 46, 10)
        self.date_hint.setGeometry(18, h - 94, w - 69, 28)
        self.drop_date.setGeometry(w - 48, h - 94, 28, 28)
        if self.found:
            self.date_hint.setText("  " + self.found.label)
            self.date_hint.setStyleSheet(
                "QPushButton{padding:0;text-align:left;border:none;border-radius:8px;background:#E4F2F3;color:"
                + ("#A0472B" if self.found.manual else accent)
                + "} QPushButton:hover{background:#CFE7EB;}"
            )
        self.date_hint.setVisible(bool(self.found))
        self.drop_date.setVisible(bool(self.found))
        self.scroll.setGeometry(16, 153, w - 32, h - 224 - (34 if self.found else 0))
        self.undo_button.setGeometry(w - 129, 51, 108, 30)
        self.tip.setGeometry(17, h - 132, w - 34, 32)
        self.entry.setGeometry(33, h - 55, w - 137, 36)
        self.clock.move(w - 94, h - 52)
        self.send.move(w - 58, h - 52)

    def resizeEvent(self, e):
        if hasattr(self, "send"):
            self.arrange()

    def paintEvent(self, e):
        p = QPainter(self)
        p.setRenderHint(QPainter.Antialiasing)
        path = QPainterPath()
        path.addRoundedRect(QRectF(0.5, 0.5, self.width() - 1, self.height() - 1), 19, 19)
        p.setClipPath(path)
        p.fillPath(path, QColor(bg))
        p.save()
        p.scale(self.width() / 372, 1)
        scene(p)
        p.restore()
        d = date.today()
        p.setPen(QColor(ink))
        p.setFont(font(16, True))
        p.drawText(21, 32, "日笺")
        p.setFont(font(26, True))
        p.drawText(20, 84, f"{d.month}月{d.day}日")
        p.setPen(QColor("#3A6173"))
        p.setFont(font(13))
        p.drawText(22, 111, "星期" + "一二三四五六日"[d.weekday()] + f"    {self.visible_count} 项待办")
        p.setPen(Qt.NoPen)
        p.setBrush(QColor(hot if self.err else "#1F897E"))
        p.drawEllipse(pt(68, 26), 3, 3)
        p.setPen(QColor(hot if self.err else "#426477"))
        p.setFont(font(11))
        p.drawText(77, 31, QFontMetrics(font(11)).elidedText(self.msg, Qt.ElideRight, self.width() - 195))
        p.setPen(stroke("#D5E5EB", 1))
        p.setBrush(QColor("#EFF5F8"))
        p.drawRoundedRect(QRectF(17, self.height() - 60, self.width() - 34, 46), 14, 14)
        p.setBrush(Qt.NoBrush)
        p.setPen(stroke("#90BCCFD8", 1))
        p.drawPath(path)


def run_self_test(win: BayV2) -> None:
    app = QApplication.instance()
    win.show()
    win.pref["sound"] = False
    t1 = win.db.create("自测提醒任务", due=datetime.now() - timedelta(seconds=5), body="正文测试", pinned=True, priority=1)
    win.db.create("自测纯日期任务", due=date(2027, 1, 6))
    win.draw()
    app.processEvents()
    assert win.visible_count == 2
    win.alarm()
    app.processEvents()
    assert len(win.popups) == 1
    card = next(iter(win.popups.values()))
    card.grab().save("v2_toast.png")
    next(b for b in card.buttons() if b.text() == "完成").click()
    app.processEvents()
    assert len(win.popups) == 0 and win.visible_count == 1
    pix = render_qr_pixmap('{"v":2,"mode":"relay","server":"https://example.com","pair_id":"p1","pair_key":"k1"}', 220)
    assert not pix.isNull() and pix.width() >= 200
    pathlib.Path("tested_v2.txt").write_text("OK", encoding="utf8")
    win.exit_app()


def main() -> None:
    demo = "--demo" in sys.argv or "--self-test" in sys.argv
    app = QApplication(sys.argv)
    app.setStyle("Fusion")
    app.setFont(font(14))
    app.setStyleSheet(
        """
        QToolTip {background:#F5FBFC;color:#16384B;border:1px solid #C6DFE5;padding:4px}
        QDialog,QMessageBox,QMenu {background:#FBFDFE;color:#18354C;}
        QLabel {background:transparent;color:#18354C}
        QMenu {padding:5px;border:1px solid #D9E5EB}
        QMenu::item {padding:8px 17px;border-radius:5px}
        QMenu::item:selected {background:#DFEFF4;color:#146C80}
        QPushButton#primary {background:#146C80;color:white;border:0;}
        """
    )

    tmp_dir = tempfile.TemporaryDirectory(prefix="daylist_v2_demo_") if demo else None
    base = pathlib.Path(tmp_dir.name) if tmp_dir else pathlib.Path(os.environ.get("LOCALAPPDATA", ".")) / "DayListV2"

    channel = None
    if not demo:
        channel = QLocalServer()
        channel.setSocketOptions(QLocalServer.UserAccessOption)
        cname = "DayListBayV2-" + hashlib.sha256(str(base).encode()).hexdigest()[:16]
        peer = QLocalSocket()
        peer.connectToServer(cname)
        if peer.waitForConnected(400):
            peer.disconnectFromServer()
            sys.exit(0)
        if not channel.listen(cname):
            QMessageBox.warning(None, "日笺 v2", "日笺 v2 已在运行，请查看系统托盘。")
            sys.exit(1)

    win = BayV2(base, demo_mode=demo)
    win.setup_tray()

    if channel is not None:
        def wake():
            while channel.hasPendingConnections():
                c = channel.nextPendingConnection()
                c.disconnectFromServer()
                c.deleteLater()
            win.request_wake()

        channel.newConnection.connect(wake)

    if "--self-test" in sys.argv:
        QTimer.singleShot(100, lambda: run_self_test(win))
        sys.exit(app.exec())

    win.show()
    if not demo:
        QTimer.singleShot(200, win, win.start_visible)
    sys.exit(app.exec())


if __name__ == "__main__":
    main()
