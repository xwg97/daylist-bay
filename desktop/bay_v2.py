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

from PySide6.QtCore import QAbstractNativeEventFilter, QEvent, QPoint, QRectF, QSize, Qt, QTimer, Signal
from PySide6.QtGui import QColor, QFontMetrics, QKeySequence, QPainter, QPainterPath, QShortcut
from PySide6.QtNetwork import QLocalServer, QLocalSocket
from PySide6.QtWidgets import (
    QApplication,
    QComboBox,
    QDialog,
    QFileDialog,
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
from dates import append_checklist_item, parse_checklist, parse_shared_text, recognize, toggle_checklist_line
from local_db import LocalDB, TaskRecord
from secret_dpapi import load_secret_json, save_secret_json
from sync_engine import RelaySyncClient, SyncConfig, SyncEngine, WebDavE2EEClient
from ui_widgets import (
    THEME,
    Choice,
    Paper,
    Picker,
    PrefsDialog,
    Sheet,
    action,
    app_stylesheet,
    build_app_icon,
    confirm_remove,
    font,
    icon,
    make_menu,
    menu_stylesheet,
    pt,
    render_qr_pixmap,
    restyle_tool,
    scene,
    set_theme_mode,
    stroke,
    style_combo,
    tool,
    txt,
)

APP_VERSION = "2.2.0"

DEFAULTS = dict(
    theme="system",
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
    if d["theme"] not in ("system", "light", "dark"):
        d["theme"] = DEFAULTS["theme"]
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
        t = THEME
        self.setWindowTitle("日笺 · 提醒")
        self.setFixedWidth(344)
        self.setStyleSheet(
            "QWidget{background:transparent}"
            f"QLabel{{background:transparent;color:{t['ink']}}}"
            f"QPushButton{{padding:6px 11px;border:none;border-radius:8px;background:{t['chip_bg']};color:{t['chip_fg']}}}"
            f"QPushButton:hover{{background:{t['chip_hover']}}}"
            f"QPushButton#primary{{background:{t['accent']};color:white}}"
            f"QPushButton#primary:hover{{background:{t['accent_hover']}}}"
            f"QPushButton#closebtn{{padding:0;background:transparent;color:{t['muted']};border-radius:7px}}"
            f"QPushButton#closebtn:hover{{background:{t['chip_bg']};color:{t['ink']}}}"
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
        head.addWidget(txt("日笺 · 提醒", 12, t["accent"], True))
        head.addStretch()
        xbtn = action("×", self.close)
        xbtn.setObjectName("closebtn")
        xbtn.setFixedSize(24, 24)
        xbtn.setFont(font(16))
        head.addWidget(xbtn)
        col.addLayout(head)
        body = txt(task.title, 15, t["ink"], True)
        body.setWordWrap(True)
        col.addWidget(body)
        col.addWidget(txt(due.strftime("%m 月 %d 日  %H:%M"), 13, t["muted"]))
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
        t = THEME
        p = QPainter(self)
        p.setRenderHint(QPainter.Antialiasing)
        path = QPainterPath()
        path.addRoundedRect(QRectF(0.5, 0.5, self.width() - 1, self.height() - 1), 14, 14)
        p.setClipPath(path)
        p.fillPath(path, QColor(t["bg"]))
        p.fillRect(0, 0, 5, self.height(), QColor(t["accent"]))
        p.setClipping(False)
        p.setBrush(Qt.NoBrush)
        p.setPen(stroke(t["sheet_border"], 1))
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

        t = THEME
        col = QVBoxLayout(self)
        col.setContentsMargins(22, 18, 22, 20)
        col.setSpacing(12)

        head = QHBoxLayout()
        head.addWidget(txt("多端同步", 17, t["ink"], True))
        head.addStretch()
        xbtn = action("×", self.reject)
        xbtn.setFixedSize(28, 28)
        head.addWidget(xbtn)
        col.addLayout(head)

        self.tabs = QTabBar()
        self.tabs.setExpanding(True)
        self.tabs.setDrawBase(False)
        self.tabs.setStyleSheet(
            f"QTabBar::tab{{padding:8px 10px;color:{t['tab_fg']};background:{t['tab_bg']};border-radius:7px}}"
            f"QTabBar::tab:selected{{background:{t['accent']};color:white}}"
        )
        for label in ("本机离线", "日笺实时同步", "WebDAV"):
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
        tip0 = txt("数据仅保存在本机", 13, t["muted"])
        l0.addWidget(tip0)
        btn_off = action("使用本机离线", self._save_offline)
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
        self.relay_url.setPlaceholderText("服务地址")
        self.relay_user = QLineEdit(cfg.username)
        self.relay_user.setPlaceholderText("同步账号")
        self.relay_pass = QLineEdit()
        self.relay_pass.setEchoMode(QLineEdit.Password)
        self.relay_pass.setPlaceholderText("同步口令")
        for lbl, w in [("服务地址", self.relay_url), ("同步账号", self.relay_user), ("同步口令", self.relay_pass)]:
            l1.addWidget(txt(lbl, 12, t["muted"]))
            l1.addWidget(w)

        row1 = QHBoxLayout()
        b_reg = action("注册", lambda: self._relay_auth(register=True))
        b_login = action("登录并同步", lambda: self._relay_auth(register=False))
        b_login.setObjectName("primary")
        row1.addWidget(b_reg)
        row1.addWidget(b_login)
        l1.addLayout(row1)

        self.btn_pair_relay = action("手机扫码配对", self._show_relay_qr)
        self.btn_pair_relay.setEnabled(cfg.is_relay_ready)
        self.btn_devices = action("已连接设备", self._open_devices)
        self.btn_devices.setEnabled(cfg.is_relay_ready)
        row_dev = QHBoxLayout()
        row_dev.setSpacing(8)
        row_dev.addWidget(self.btn_pair_relay, 1)
        row_dev.addWidget(self.btn_devices, 1)
        l1.addLayout(row_dev)
        self.stack.addWidget(p1)

        # Page 2: Jianguoyun / WebDAV E2EE
        p2 = QWidget()
        l2 = QVBoxLayout(p2)
        l2.setContentsMargins(0, 4, 0, 4)
        l2.setSpacing(8)
        self.dav_preset = style_combo(QComboBox())
        self.dav_preset.addItems(["坚果云", "Nextcloud", "自定义"])
        self.dav_url = QLineEdit(cfg.webdav_url or "https://dav.jianguoyun.com/dav/DayListBay/")
        self.dav_user = QLineEdit(cfg.webdav_user)
        self.dav_user.setPlaceholderText("网盘账号")
        self.dav_pass = QLineEdit(cfg.webdav_pass)
        self.dav_pass.setEchoMode(QLineEdit.Password)
        self.dav_pass.setPlaceholderText("应用密码")
        self.dav_secret = QLineEdit()
        self.dav_secret.setEchoMode(QLineEdit.Password)
        self.dav_secret.setPlaceholderText("加密口令")

        def on_preset(idx: int):
            if idx == 0:
                self.dav_url.setText("https://dav.jianguoyun.com/dav/DayListBay/")
            elif idx == 1:
                self.dav_url.setPlaceholderText("https://nextcloud/remote.php/dav/files/user/DayListBay/")

        self.dav_preset.currentIndexChanged.connect(on_preset)
        for lbl, w in [
            ("预设", self.dav_preset),
            ("WebDAV 地址", self.dav_url),
            ("账号", self.dav_user),
            ("应用密码", self.dav_pass),
            ("加密口令", self.dav_secret),
        ]:
            l2.addWidget(txt(lbl, 12, t["muted"]))
            l2.addWidget(w)

        row2 = QHBoxLayout()
        b_dav_save = action("保存并同步", self._save_webdav)
        b_dav_save.setObjectName("primary")
        self.btn_pair_dav = action("手机扫码配对", self._show_webdav_qr)
        self.btn_pair_dav.setEnabled(cfg.is_webdav_ready)
        row2.addWidget(b_dav_save)
        row2.addWidget(self.btn_pair_dav)
        l2.addLayout(row2)
        self.stack.addWidget(p2)

        self.status_lbl = txt("", 12, t["accent"])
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
            self.btn_devices.setEnabled(True)
            self.status_lbl.setText("已连接并启动实时同步")
        except Exception as ex:
            self.status_lbl.setText(f"连接失败：{ex}")

    def _open_devices(self) -> None:
        cfg = self.win.sync_config
        if not cfg.is_relay_ready:
            return
        dlg = DevicesDialog(self, cfg)
        dlg.exec()
        dlg.deleteLater()

    def _show_relay_qr(self) -> None:
        cfg = self.win.sync_config
        if not cfg.is_relay_ready:
            return
        try:
            client = RelaySyncClient(cfg.server_url, cfg.access_token)
            qr_payload, ttl = client.create_pairing_qr(cfg)
            self._open_qr_popup(qr_payload, f"单次有效（{ttl} 秒）")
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
        self._open_qr_popup(payload, "手机扫码导入配置")

    def _open_qr_popup(self, payload: str, subtitle: str) -> None:
        t = THEME
        dlg = Sheet(self)
        dlg.setFixedWidth(320)
        box = QVBoxLayout(dlg)
        box.setContentsMargins(20, 18, 20, 18)
        box.setSpacing(10)
        box.addWidget(txt("手机扫码配对", 17, t["ink"], True))
        lbl = QLabel()
        lbl.setAlignment(Qt.AlignCenter)
        lbl.setPixmap(render_qr_pixmap(payload, 240))
        box.addWidget(lbl)
        if subtitle:
            sub = txt(subtitle, 12, t["muted"])
            sub.setAlignment(Qt.AlignCenter)
            box.addWidget(sub)
        ok = action("关闭", dlg.accept)
        ok.setObjectName("primary")
        box.addWidget(ok)
        dlg.exec()
        dlg.deleteLater()


class DevicesDialog(Sheet):
    """Manage paired relay devices (view active devices & revoke lost/old tokens)."""

    def __init__(self, parent, cfg: SyncConfig):
        super().__init__(parent)
        t = THEME
        self.cfg = cfg
        self.setFixedWidth(420)
        self.setWindowTitle("已连接设备")

        col = QVBoxLayout(self)
        col.setContentsMargins(22, 18, 22, 18)
        col.setSpacing(10)

        head = QHBoxLayout()
        head.addWidget(txt("已连接设备", 17, t["ink"], True))
        head.addStretch()
        ref = action("刷新", self.reload_devices)
        xbtn = action("×", self.accept)
        xbtn.setFixedSize(28, 28)
        head.addWidget(ref)
        head.addWidget(xbtn)
        col.addLayout(head)

        self.list_box = QVBoxLayout()
        self.list_box.setSpacing(6)
        col.addLayout(self.list_box)

        self.status = txt("", 12, t["accent"])
        self.status.setWordWrap(True)
        col.addWidget(self.status)

        self.reload_devices()

    def _clear_list(self) -> None:
        while self.list_box.count():
            item = self.list_box.takeAt(0)
            w = item.widget()
            if w:
                w.deleteLater()

    def reload_devices(self) -> None:
        t = THEME
        self._clear_list()
        self.status.setText("加载中…")
        QApplication.processEvents()
        try:
            client = RelaySyncClient(self.cfg.server_url, self.cfg.access_token)
            cur_id, devices = client.list_devices()
        except Exception as ex:
            self.status.setText(f"加载失败：{ex}")
            return
        if not devices:
            self.list_box.addWidget(txt("暂无设备", 13, t["muted"]))
        for d in devices:
            did = str(d.get("device_id") or "")
            dname = str(d.get("device_name") or "未命名设备")
            seen_ms = int(d.get("last_seen_at") or 0)
            seen_str = datetime.fromtimestamp(seen_ms / 1000.0).strftime("%m-%d %H:%M") if seen_ms > 0 else "未知"
            is_cur = did == cur_id

            card = QFrame()
            card.setObjectName("itemCard")
            card.setStyleSheet(f"QFrame#itemCard{{background:{t['card']};border:1px solid {t['card_border']};border-radius:10px}}")
            row = QHBoxLayout(card)
            row.setContentsMargins(12, 9, 10, 9)
            info = QVBoxLayout()
            info.setSpacing(2)
            info.addWidget(txt(dname + ("（本机）" if is_cur else ""), 14, t["accent"] if is_cur else t["ink"], True))
            info.addWidget(txt(seen_str, 12, t["muted"]))
            row.addLayout(info, 1)
            if not is_cur:
                rm = action("移除", lambda _, tid=did, nm=dname: self._revoke(tid, nm))
                rm.setStyleSheet(
                    f"QPushButton{{padding:5px 12px;border:0;border-radius:7px;background:{t['danger_bg']};color:{t['hot']}}}"
                    f"QPushButton:hover{{background:{t['danger_bg_hover']}}}"
                )
                row.addWidget(rm)
            self.list_box.addWidget(card)
        self.status.setText(f"{len(devices)} 台设备")

    def _revoke(self, device_id: str, device_name: str) -> None:
        try:
            client = RelaySyncClient(self.cfg.server_url, self.cfg.access_token)
            client.delete_device(device_id)
            self.status.setText(f"已移除设备：{device_name}")
            self.reload_devices()
        except Exception as ex:
            self.status.setText(f"移除失败：{ex}")


class ImportTextDialog(Sheet):
    """Smart clipboard/notice extractor: extracts title, date/time, and preserves full notice in body."""

    def __init__(self, win: "BayV2", raw_text: str):
        super().__init__(win)
        t = THEME
        self.win = win
        self.setFixedWidth(440)
        self.setWindowTitle("提取待办")

        title_s, body_s, due_val, hint_s = parse_shared_text(raw_text)
        self.due_val = due_val

        col = QVBoxLayout(self)
        col.setContentsMargins(22, 18, 22, 18)
        col.setSpacing(10)

        head = QHBoxLayout()
        head.addWidget(txt("提取待办", 17, t["ink"], True))
        head.addStretch()
        xbtn = tool(self, 0, 0, "close", "关闭", self.reject)
        xbtn.setFixedSize(28, 28)
        head.addWidget(xbtn)
        col.addLayout(head)

        col.addWidget(txt("标题", 12, t["muted"], True))
        self.title_edit = QLineEdit(title_s)
        self.title_edit.setPlaceholderText("标题")
        col.addWidget(self.title_edit)

        date_row = QHBoxLayout()
        date_row.setSpacing(8)
        self.date_btn = action("", self._pick_due)
        self.clear_date_btn = action("清除", self._clear_due)
        date_row.addWidget(self.date_btn, 1)
        date_row.addWidget(self.clear_date_btn)
        col.addLayout(date_row)

        col.addWidget(txt("正文", 12, t["muted"], True))
        self.body_edit = QPlainTextEdit(body_s)
        self.body_edit.setFixedHeight(130)
        self.body_edit.setFont(font(13))
        self.body_edit.setStyleSheet(
            f"QPlainTextEdit{{padding:8px;border:1px solid {t['input_border']};border-radius:8px;background:{t['surface']};color:{t['ink']}}}"
        )
        col.addWidget(self.body_edit)

        self.hint_lbl = txt(hint_s, 12, t["muted"])
        self.hint_lbl.setVisible(bool(hint_s))
        col.addWidget(self.hint_lbl)

        btns = QHBoxLayout()
        btns.addStretch()
        cancel = action("取消", self.reject)
        ok = action("保存", self._submit)
        ok.setObjectName("primary")
        ok.setDefault(True)
        btns.addWidget(cancel)
        btns.addWidget(ok)
        col.addLayout(btns)

        QShortcut(QKeySequence("Ctrl+Return"), self).activated.connect(self._submit)
        self._refresh_due_btn()

    def _refresh_due_btn(self) -> None:
        d = self.due_val
        if isinstance(d, datetime):
            self.date_btn.setText("⏰  " + d.strftime("%Y-%m-%d  %H:%M") + "  ▾")
        elif isinstance(d, date):
            self.date_btn.setText("📅  " + d.strftime("%Y-%m-%d  仅日期") + "  ▾")
        else:
            self.date_btn.setText("添加日期和时间  ▾")
        self.clear_date_btn.setVisible(d is not None)

    def _clear_due(self) -> None:
        self.due_val = None
        self._refresh_due_btn()

    def _pick_due(self) -> None:
        pop = Sheet(self, True)
        box = QVBoxLayout(pop)
        box.setContentsMargins(17, 15, 17, 16)
        picker = Picker(self.due_val, clear=True, repeat=False)
        box.addWidget(picker)

        def on_sel(x):
            self.due_val = x
            self._refresh_due_btn()

        picker.changed.connect(on_sel)
        done_b = action("确定", pop.accept)
        done_b.setObjectName("primary")
        box.addWidget(done_b)
        pop.exec()
        pop.deleteLater()

    def _submit(self) -> None:
        title = self.title_edit.text().strip()
        if not title:
            self.hint_lbl.setText("请填写标题")
            self.hint_lbl.show()
            self.title_edit.setFocus()
            return
        self.win.db.create(title, due=self.due_val, body=self.body_edit.toPlainText().strip())
        self.win.draw()
        self.win.engine.sync_async()
        self.win.feedback("已创建待办")
        self.accept()


class DataToolsDialog(Sheet):
    """Trash recovery + JSON / ICS backup export and import."""

    def __init__(self, win: "BayV2"):
        super().__init__(win)
        t = THEME
        self.win = win
        self.setFixedWidth(448)
        self.setWindowTitle("备份与回收站")

        col = QVBoxLayout(self)
        col.setContentsMargins(22, 18, 22, 18)
        col.setSpacing(12)

        head = QHBoxLayout()
        head.addWidget(txt("备份与回收站", 18, t["ink"], True))
        head.addStretch()
        xbtn = tool(self, 0, 0, "close", "关闭", self.accept)
        xbtn.setFixedSize(28, 28)
        head.addWidget(xbtn)
        col.addLayout(head)

        self.tabs = QTabBar()
        self.tabs.setExpanding(True)
        self.tabs.setDrawBase(False)
        self.tabs.setCursor(Qt.PointingHandCursor)
        self.tabs.setFont(font(14))
        self.tabs.setStyleSheet(
            f"QTabBar::tab{{padding:8px 16px;margin-right:4px;color:{t['tab_fg']};background:{t['tab_bg']};border-radius:8px}}"
            f"QTabBar::tab:selected{{background:{t['accent']};color:white;font-weight:bold}}"
        )
        self.tabs.addTab("回收站")
        self.tabs.addTab("导出与恢复")
        col.addWidget(self.tabs)

        self.stack = QStackedWidget()
        col.addWidget(self.stack)
        self.tabs.currentChanged.connect(self.stack.setCurrentIndex)

        # Page 0: Trash
        p0 = QWidget()
        l0 = QVBoxLayout(p0)
        l0.setContentsMargins(0, 4, 0, 0)
        l0.setSpacing(8)
        self.trash_scroll = QScrollArea()
        self.trash_scroll.setWidgetResizable(True)
        self.trash_scroll.setFixedHeight(250)
        self.trash_scroll.setFrameShape(QFrame.NoFrame)
        self.trash_scroll.setStyleSheet("QScrollArea,QScrollArea>QWidget>QWidget{background:transparent;border:none}")
        l0.addWidget(self.trash_scroll)
        self.stack.addWidget(p0)

        # Page 1: Export / Import
        p1 = QWidget()
        l1 = QVBoxLayout(p1)
        l1.setContentsMargins(0, 8, 0, 0)
        l1.setSpacing(10)

        btn_json = action("导出 JSON", self._export_json)
        btn_json.setObjectName("primary")
        btn_ics = action("导出日历 (.ics)", self._export_ics)
        btn_imp = action("导入 JSON", self._import_json)
        for b in (btn_json, btn_ics, btn_imp):
            b.setFixedHeight(40)
            l1.addWidget(b)
        l1.addStretch()
        self.stack.addWidget(p1)

        self.status = txt("", 12, t["accent"])
        self.status.setWordWrap(True)
        col.addWidget(self.status)

        self._render_trash()

    def _render_trash(self) -> None:
        t = THEME
        items = self.win.db.list_deleted()
        host = QWidget()
        host.setObjectName("trashHost")
        host.setStyleSheet("QWidget#trashHost{background:transparent}")
        box = QVBoxLayout(host)
        box.setContentsMargins(0, 0, 0, 0)
        box.setSpacing(6)
        if not items:
            empty = txt("回收站是空的", 14, t["muted"])
            empty.setAlignment(Qt.AlignCenter)
            box.addStretch()
            box.addWidget(empty)
            box.addStretch()
        else:
            for item_rec in items:
                card = QFrame()
                card.setObjectName("itemCard")
                card.setStyleSheet(f"QFrame#itemCard{{background:{t['card']};border:1px solid {t['card_border']};border-radius:10px}}")
                row = QHBoxLayout(card)
                row.setContentsMargins(12, 8, 10, 8)
                info = QVBoxLayout()
                info.setSpacing(2)
                info.addWidget(txt(item_rec.title.replace("\n", " "), 14, t["ink"], True))
                ts = datetime.fromtimestamp((item_rec.deleted_millis or 0) / 1000.0).strftime("%Y-%m-%d %H:%M")
                info.addWidget(txt(ts, 11, t["muted"]))
                row.addLayout(info, 1)
                rb = action("恢复", lambda _, tid=item_rec.id: self._restore_item(tid))
                rb.setObjectName("primary")
                row.addWidget(rb)
                box.addWidget(card)
            box.addStretch()
        self.trash_scroll.setWidget(host)

    def _restore_item(self, task_id: str) -> None:
        self.win.db.restore(task_id)
        self.win.draw()
        self.win.engine.sync_async()
        self.status.setText("已恢复事项并同步")
        self._render_trash()

    def _export_json(self) -> None:
        default_name = f"DayListBay-backup-{date.today().isoformat()}.json"
        path, _ = QFileDialog.getSaveFileName(self, "导出 JSON 备份", default_name, "JSON 文件 (*.json)")
        if not path:
            return
        try:
            pathlib.Path(path).write_text(self.win.db.export_json(), encoding="utf-8")
            self.status.setText(f"已导出 JSON 备份至：{pathlib.Path(path).name}")
        except OSError as ex:
            self.status.setText(f"导出失败：{ex}")

    def _export_ics(self) -> None:
        default_name = f"DayListBay-{date.today().isoformat()}.ics"
        path, _ = QFileDialog.getSaveFileName(self, "导出通用日历 (.ics)", default_name, "iCalendar (*.ics)")
        if not path:
            return
        try:
            pathlib.Path(path).write_text(self.win.db.export_ics(), encoding="utf-8")
            self.status.setText(f"已导出 ICS 文件至：{pathlib.Path(path).name}")
        except OSError as ex:
            self.status.setText(f"导出失败：{ex}")

    def _import_json(self) -> None:
        path, _ = QFileDialog.getOpenFileName(self, "选择 JSON 备份文件", "", "JSON 文件 (*.json)")
        if not path:
            return
        try:
            raw = pathlib.Path(path).read_text(encoding="utf-8")
            added, updated = self.win.db.import_json(raw)
            self.win.draw()
            self.win.engine.sync_async()
            self.status.setText(f"导入完成：新增 {added} 条，更新 {updated} 条，已自动开始同步")
        except Exception as ex:
            self.status.setText(f"导入失败：{ex}")


class GlobalHotkeyFilter(QAbstractNativeEventFilter):
    """Win32 global hotkey Alt+Shift+D to wake Bay from any application."""

    HOTKEY_ID = 0xD121

    def __init__(self, on_trigger):
        super().__init__()
        self.on_trigger = on_trigger

    def nativeEventFilter(self, eventType, message):
        if sys.platform == "win32" and eventType in (b"windows_generic_MSG", b"windows_dispatcher_MSG"):
            try:
                class _MSG(ctypes.Structure):
                    _fields_ = [
                        ("hwnd", ctypes.c_void_p),
                        ("message", ctypes.c_uint),
                        ("wParam", ctypes.c_size_t),
                        ("lParam", ctypes.c_ssize_t),
                    ]
                msg = _MSG.from_address(int(message))
                if msg.message == 0x0312 and msg.wParam == self.HOTKEY_ID:  # WM_HOTKEY
                    self.on_trigger()
                    return True, 0
            except Exception:
                pass
        return False, 0


def line_height(win: "BayV2") -> int:
    return max(35, win.rowfont + 20)


class Row(QWidget):
    def __init__(self, task: TaskRecord, win: "BayV2"):
        super().__init__()
        t = THEME
        self.setFixedHeight(line_height(win))
        self.task = task
        self.win = win
        box = QToolButton(self)
        box.setGeometry(5, (self.height() - 18) // 2, 18, 18)
        box.setCursor(Qt.PointingHandCursor)
        box.setStyleSheet(
            f"QToolButton{{border:1.5px solid {t['circle_border']};border-radius:9px;background:transparent}}"
            f"QToolButton:hover{{border-color:{t['accent']};background:{t['circle_hover_bg']}}}"
        )
        if task.is_done:
            box.setIcon(icon("tick", "white"))
            box.setIconSize(QSize(15, 15))
            box.setStyleSheet(
                f"QToolButton{{border:0;border-radius:9px;background:{t['completed_check']}}}"
                f"QToolButton:hover{{background:{t['completed_check_hover']}}}"
            )
        elif task.priority:
            hue = {1: "#D35545", 5: "#DB912E", 9: "#508ECB"}.get(task.priority, t["circle_border"])
            box.setStyleSheet(
                f"QToolButton{{border:2px solid {hue};border-radius:9px;background:#15{hue[1:]}}}"
                f"QToolButton:hover{{background:#46{hue[1:]}}}"
            )
        box.clicked.connect(lambda: win.complete_by_id(task.id))

        title = task.title.replace("\n", " ")
        self.title = txt(title, win.rowfont, t["ink"])
        self.title.setParent(self)
        self.full = title
        if task.pinned and not task.is_done:
            self.title.setFont(font(win.rowfont, True))
            self.title.setStyleSheet(f"color:{t['pinned']};background:transparent")

        due = task.due_local_datetime()
        stamp = ""
        if due:
            stamp = due.strftime("%m/%d" if due.year == date.today().year else "%Y/%m/%d")
            if task.due_type == "datetime":
                stamp += due.strftime("  %H:%M")
        stamp_col = t["hot"] if due and due < datetime.now() and not task.is_done else t["muted"]
        self.when = txt(stamp, min(14, max(12, win.rowfont - 1)), stamp_col, True)
        self.when.setParent(self)
        self.when.setAlignment(Qt.AlignRight | Qt.AlignVCenter)
        if task.is_done:
            f = self.title.font()
            f.setStrikeOut(True)
            self.title.setFont(f)
            for l in (self.title, self.when):
                l.setStyleSheet(f"color:{t['completed_text']};background:transparent")

        self.rep = QLabel(self)
        self.has_rep = bool(task.rrule)
        if self.has_rep:
            self.rep.setPixmap(icon("loop", t["completed_text"] if task.is_done else t["muted"]).pixmap(14, 14))
            self.rep.setAlignment(Qt.AlignCenter)
        else:
            self.rep.hide()

        self.indicator: QLabel | None = None
        self.indicator_is_badge = False
        chk_items = parse_checklist(task.body)
        if chk_items:
            done_n = sum(1 for _, chk, _ in chk_items if chk)
            badge = QLabel(f"{done_n}/{len(chk_items)}", self)
            badge.setFont(font(11, True))
            badge.setAlignment(Qt.AlignCenter)
            if task.is_done:
                badge.setStyleSheet(
                    f"background:{t['disabled_bg']};color:{t['completed_text']};border-radius:6px;padding:1px 5px"
                )
            else:
                badge.setStyleSheet(
                    f"background:{t['badge_bg']};color:{t['badge_fg']};border-radius:6px;padding:1px 5px"
                )
            self.indicator = badge
            self.indicator_is_badge = True
        elif task.body.strip():
            note_lbl = QLabel(self)
            note_col = t["completed_text"] if task.is_done else t["muted"]
            note_lbl.setPixmap(icon("note", note_col).pixmap(12, 12))
            note_lbl.setAlignment(Qt.AlignCenter)
            self.indicator = note_lbl

        self.setCursor(Qt.PointingHandCursor)
        self.setMouseTracking(True)
        self.setAttribute(Qt.WA_Hover, True)
        self._hovered = False

    def enterEvent(self, e):
        self._hovered = True
        self.update()
        super().enterEvent(e)

    def leaveEvent(self, e):
        self._hovered = False
        self.update()
        super().leaveEvent(e)

    def mouseReleaseEvent(self, e):
        if e.button() == Qt.LeftButton and self.rect().contains(e.position().toPoint()):
            self.win.open_details(self.task.id)

    def contextMenuEvent(self, e):
        m = make_menu(self)
        m.addAction("取消置顶" if self.task.pinned else "置顶", lambda: self.win.toggle_pin(self.task.id))
        m.addSeparator()
        today = date.today()
        next_mon = today + timedelta(days=7 - today.weekday())
        m.addAction("改到今天", lambda: self.win.reschedule_task(self.task.id, today))
        m.addAction("改到明天", lambda: self.win.reschedule_task(self.task.id, today + timedelta(days=1)))
        m.addAction("改到下周一", lambda: self.win.reschedule_task(self.task.id, next_mon))
        m.addSeparator()
        m.addAction("复制标题", lambda: (QApplication.clipboard().setText(self.task.title), self.win.feedback("已复制标题")))
        if self.task.body.strip():
            m.addAction("复制正文", lambda: (QApplication.clipboard().setText(self.task.body), self.win.feedback("已复制正文")))
        m.addSeparator()
        m.addAction("删除", lambda: self.win.delete_task_quick(self.task.id))
        m.exec(e.globalPos())

    def resizeEvent(self, e):
        w = self.width()
        h = self.height()
        right = w - 6
        if self.when.text():
            ww = self.when.sizeHint().width()
            self.when.setGeometry(right - ww, 0, ww, h)
            right -= ww + 6
        else:
            self.when.setGeometry(w, 0, 0, h)
        if self.has_rep:
            self.rep.setGeometry(right - 16, 0, 16, h)
            right -= 21
        if self.indicator is not None:
            if self.indicator_is_badge:
                iw = max(28, self.indicator.sizeHint().width())
                ih = 18
                self.indicator.setGeometry(right - iw, (h - ih) // 2, iw, ih)
                right -= iw + 6
            else:
                self.indicator.setGeometry(right - 14, (h - 14) // 2, 14, 14)
                right -= 19
        title_w = max(40, right - 36)
        self.title.setGeometry(36, 0, title_w, h)
        self.title.setText(self.title.fontMetrics().elidedText(self.full, Qt.ElideRight, title_w))

    def paintEvent(self, e):
        t = THEME
        p = QPainter(self)
        p.setRenderHint(QPainter.Antialiasing)
        if self._hovered or self.underMouse():
            p.setPen(stroke(t["hover_border"], 0.9))
            p.setBrush(QColor(t["hover_bg"]))
            p.drawRoundedRect(QRectF(0.5, 1.0, self.width() - 1.0, self.height() - 2.0), 9, 9)
        else:
            p.setPen(stroke(t["divider"], 0.85))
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
        self.search_open = False
        self.search_query = ""
        self.search_filter = "all"

        self.setWindowTitle("日笺 · 海湾")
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
        QShortcut(QKeySequence("Ctrl+F"), self).activated.connect(self.open_search)
        QShortcut(QKeySequence("Ctrl+Shift+V"), self).activated.connect(self.open_clipboard_import)
        QShortcut(QKeySequence("Escape"), self).activated.connect(self._on_escape)

        self.search_btn = tool(self, 224, 10, "search", "搜索与筛选 (Ctrl+F)", self.toggle_search)
        self.refresh = tool(self, 258, 10, "sync", "立即同步", lambda: self.engine.sync_async())
        self.more = tool(self, 292, 10, "more", "更多选项", self.menu)
        self.exitbtn = tool(self, 326, 10, "close", "收起到系统托盘，保持提醒和实时同步", self.close)

        # Inline search & quick-filter bar (hidden by default)
        self.search_panel = QWidget(self)
        self.search_panel.setObjectName("searchPanel")
        self.search_panel.setStyleSheet("QWidget#searchPanel{background:transparent}")
        sp_lay = QVBoxLayout(self.search_panel)
        sp_lay.setContentsMargins(0, 0, 0, 0)
        sp_lay.setSpacing(5)

        sr_row = QHBoxLayout()
        sr_row.setContentsMargins(0, 0, 0, 0)
        sr_row.setSpacing(6)
        self.search_input = QLineEdit()
        self.search_input.setPlaceholderText("搜索…")
        self.search_input.setFont(font(13))
        self.search_input.textChanged.connect(self._on_search_changed)
        self.sr_close = QPushButton("×")
        self.sr_close.setFixedSize(26, 26)
        self.sr_close.setCursor(Qt.PointingHandCursor)
        self.sr_close.clicked.connect(self.close_search)
        sr_row.addWidget(self.search_input, 1)
        sr_row.addWidget(self.sr_close)
        sp_lay.addLayout(sr_row)

        chip_row = QHBoxLayout()
        chip_row.setContentsMargins(0, 0, 0, 0)
        chip_row.setSpacing(5)
        self.filter_btns: dict[str, QPushButton] = {}
        for key, label in [("all", "全部"), ("pinned", "置顶"), ("dated", "有日期"), ("notes", "含正文"), ("done", "已完成")]:
            b = QPushButton(label)
            b.setCheckable(True)
            b.setChecked(key == "all")
            b.setCursor(Qt.PointingHandCursor)
            b.setFont(font(11))
            b.clicked.connect(lambda _, k=key: self._set_search_filter(k))
            self.filter_btns[key] = b
            chip_row.addWidget(b)
        chip_row.addStretch()
        sp_lay.addLayout(chip_row)
        self.search_panel.hide()

        self.scroll = QScrollArea(self)
        self.scroll.setWidgetResizable(True)
        self.scroll.setHorizontalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
        self.scroll.setFrameShape(QFrame.NoFrame)

        self.entry = QLineEdit(self)
        self.entry.setPlaceholderText("添加待办…")
        self.entry.setFont(font(14))
        self.entry.returnPressed.connect(self.add_quick)
        self.entry.textChanged.connect(self.preview_date)

        self.date_hint = QPushButton(self)
        self.date_hint.setFont(font(12))
        self.date_hint.clicked.connect(self.timed)
        self.drop_date = QPushButton("×", self)
        self.drop_date.clicked.connect(self.ignore_date)

        self.undo_button = QPushButton("已完成  ·  撤销", self)
        self.undo_button.setFont(font(12))
        self.undo_button.hide()
        self.undo_button.clicked.connect(self.undo_complete)
        self.undo_timer = QTimer(self)
        self.undo_timer.setSingleShot(True)
        self.undo_timer.timeout.connect(self._clear_undo)

        self.tip = QLabel(self)
        self.tip.setAlignment(Qt.AlignCenter)
        self.tip.setFont(font(12))
        self.tip.hide()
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

    def apply_theme_styles(self, mode: str | None = None) -> None:
        resolved_mode = mode if mode in ("system", "light", "dark") else self.pref["theme"]
        set_theme_mode(resolved_mode)
        t = THEME
        app = QApplication.instance()
        if app is not None:
            app.setStyleSheet(app_stylesheet())
        restyle_tool(self.search_btn, "search")
        restyle_tool(self.refresh, "sync")
        restyle_tool(self.more, "more")
        restyle_tool(self.exitbtn, "close")
        restyle_tool(self.clock, "time")
        restyle_tool(self.send, "send", True)
        self.search_input.setStyleSheet(
            f"QLineEdit{{padding:5px 10px;border:1px solid {t['border']};border-radius:9px;background:{t['search_bg']};color:{t['ink']}}}"
            f"QLineEdit:focus{{border-color:{t['accent']};background:{t['surface']}}}"
        )
        self.sr_close.setStyleSheet(
            f"QPushButton{{padding:0;border:0;border-radius:8px;background:{t['chip_bg']};color:{t['chip_fg']}}}"
            f"QPushButton:hover{{background:{t['chip_hover']}}}"
        )
        for b in self.filter_btns.values():
            b.setStyleSheet(
                f"QPushButton{{padding:3px 9px;border:0;border-radius:7px;background:{t['chip_bg']};color:{t['chip_fg']}}}"
                f"QPushButton:hover{{background:{t['chip_hover']}}}"
                f"QPushButton:checked{{background:{t['accent']};color:white}}"
            )
        self.scroll.setStyleSheet(
            "QScrollArea,QScrollArea>QWidget>QWidget{background:transparent;border:none}"
            "QScrollBar:vertical{width:4px;background:transparent}"
            f"QScrollBar::handle:vertical{{background:{t['scroll_handle']};border-radius:2px;min-height:24px}}"
            "QScrollBar::add-line:vertical,QScrollBar::sub-line:vertical{height:0px}"
        )
        self.entry.setStyleSheet(f"border:0;background:transparent;color:{t['ink']};")
        self.drop_date.setStyleSheet(
            f"padding:0;color:{t['chip_fg']};border:0;background:{t['date_hint_bg']};border-radius:8px"
        )
        self.undo_button.setStyleSheet(
            f"QPushButton{{background:{t['accent']};color:white;border:none;border-radius:10px}}"
            f"QPushButton:hover{{background:{t['accent_hover']}}}"
        )
        self.tip.setStyleSheet(
            f"background:{t['toast_bg']};color:{t['toast_fg']};border-radius:9px"
        )
        if getattr(self, "tray_menu", None) is not None:
            self.tray_menu.setStyleSheet(menu_stylesheet())
        self.arrange()
        self.draw()
        self.update()

    def layout_for(self, d: dict) -> None:
        screen = self.screen() or QApplication.primaryScreen()
        max_h = screen.availableGeometry().height() - 12 if screen else 900
        self.resize(d["width"], min(d["height"], max_h))
        self.setWindowOpacity(d["opacity"] / 100.0)
        self.rowfont = d["size"]
        self.apply_theme_styles(d.get("theme", self.pref["theme"]))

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

    def toggle_search(self) -> None:
        if self.search_open:
            self.close_search()
        else:
            self.open_search()

    def open_search(self) -> None:
        self.search_open = True
        self.search_panel.show()
        self.arrange()
        self.search_input.setFocus()
        self.search_input.selectAll()
        self.draw()

    def close_search(self) -> None:
        if not self.search_open:
            return
        self.search_open = False
        self.search_query = ""
        self.search_filter = "all"
        self.search_input.blockSignals(True)
        self.search_input.clear()
        self.search_input.blockSignals(False)
        for k, b in self.filter_btns.items():
            b.setChecked(k == "all")
        self.search_panel.hide()
        self.arrange()
        self.draw()

    def _on_escape(self) -> None:
        if self.search_open:
            self.close_search()

    def _on_search_changed(self, text: str) -> None:
        self.search_query = text.strip().casefold()
        self.draw()

    def _set_search_filter(self, key: str) -> None:
        self.search_filter = key
        for k, b in self.filter_btns.items():
            b.setChecked(k == key)
        self.draw()

    def draw(self) -> None:
        offset = self.scroll.verticalScrollBar().value()
        tasks = self.db.list_active()
        today = date.today()
        self.draw_date = today
        monday = today - timedelta(days=today.weekday())
        shown = [t for t in tasks if not self.pref["hide"] or t.due_local_datetime() is not None]
        self.visible_count = sum(not t.is_done for t in shown)

        filtering = self.search_open and (bool(self.search_query) or self.search_filter != "all")
        if filtering:
            q = self.search_query
            flt = self.search_filter
            matched: list[TaskRecord] = []
            for t in tasks:
                if flt == "pinned" and (not t.pinned or t.is_done):
                    continue
                elif flt == "dated" and (t.due_local_datetime() is None or t.is_done):
                    continue
                elif flt == "notes" and not t.body.strip():
                    continue
                elif flt == "done" and not t.is_done:
                    continue
                if q and q not in t.title.casefold() and q not in t.body.casefold():
                    continue
                matched.append(t)
            matched.sort(key=lambda x: (x.is_done, not x.pinned, x.due_local_datetime() or datetime.max))

            host = QWidget()
            host.setObjectName("listHost")
            host.setStyleSheet("QWidget#listHost{background:transparent}")
            col = QVBoxLayout(host)
            col.setSpacing(0)
            col.setContentsMargins(0, 0, 0, 0)
            hdr = QHBoxLayout()
            hdr.setContentsMargins(5, 2, 5, 4)
            hdr.addWidget(txt("搜索结果", 14, THEME["accent"], True))
            hdr.addSpacing(8)
            hdr.addWidget(txt(f"{len(matched)} 条", 12, THEME["muted"]))
            hdr.addStretch()
            col.addLayout(hdr)
            if matched:
                if len(matched) > 50:
                    col.addWidget(History(matched, self))
                else:
                    for item in matched:
                        col.addWidget(Row(item, self))
            else:
                col.addStretch()
                empty = txt("未找到匹配的待办", 15, THEME["muted"], True)
                empty.setAlignment(Qt.AlignCenter)
                col.addWidget(empty)
            col.addStretch()
            old = self.scroll.takeWidget()
            if old:
                old.hide()
                old.deleteLater()
            self.scroll.setWidget(host)
            self.update()
            return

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
        host.setObjectName("listHost")
        host.setStyleSheet("QWidget#listHost{background:transparent}")
        col = QVBoxLayout(host)
        col.setSpacing(0)
        col.setContentsMargins(0, 0, 0, 0)

        groups = [(k, v) for k, v in [("本周", this_week), ("未完成", todo)] if v]
        for idx, (k, items) in enumerate(groups):
            if idx:
                col.addSpacing(7)
            line = QHBoxLayout()
            line.setContentsMargins(5, 2, 5, 2)
            line.addWidget(txt(k, 14, THEME["accent"], True))
            line.addSpacing(8)
            line.addWidget(txt(str(len(items)), 12, THEME["muted"]))
            line.addStretch()
            col.addLayout(line)
            for item in items:
                col.addWidget(Row(item, self))

        if finished:
            col.addSpacing(7)
            toggle = action(("▾  收起已完成" if self.history_open else "▸  查看已完成") + f"   {len(finished)}", self._toggle_history)
            toggle.setObjectName("historyToggle")
            toggle.setFixedHeight(30)
            toggle.setStyleSheet(
                f"QPushButton{{border:none;background:transparent;text-align:left;color:{THEME['hist_fg']};padding:2px 5px}}"
                f"QPushButton:hover{{background:{THEME['hist_hover']};border-radius:7px}}"
            )
            col.addWidget(toggle)
            if self.history_open:
                if len(finished) > 40:
                    col.addWidget(History(finished, self))
                else:
                    for item in finished:
                        col.addWidget(Row(item, self))

        if not shown:
            col.addStretch()
            lbl = txt("已隐藏无日期任务" if tasks else "还没有待办", 16, THEME["ink"], True)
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
        t = THEME
        head = QHBoxLayout()
        head.addWidget(txt("安排时间", 16, t["ink"], True))
        head.addStretch()
        close_btn = action("×", w.reject)
        close_btn.setFixedSize(28, 28)
        head.addWidget(close_btn)
        col.addLayout(head)

        title = QPlainTextEdit()
        title.setPlainText(self.entry.text())
        title.setFixedHeight(60)
        col.addWidget(title)
        hint = txt("", 12, t["accent"])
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

        t = THEME
        status_row = QHBoxLayout()
        status_row.setSpacing(8)
        dot = QLabel()
        dot.setFixedSize(9, 9)
        dot.setStyleSheet("border-radius:4px;background:" + (t["muted"] if task.is_done else t["status_ok"]))
        status_row.addWidget(dot)
        status_row.addWidget(txt("已完成" if task.is_done else "待办", 14, t["accent"], True))
        status_row.addStretch()
        col.addLayout(status_row)
        col.addSpacing(9)

        meta = QHBoxLayout()
        meta.setSpacing(7)
        clk = QLabel()
        clk.setPixmap(icon("time", t["muted"]).pixmap(16, 16))
        meta.addWidget(clk)
        schedule = QPushButton()
        schedule.setAutoDefault(False)
        schedule.setStyleSheet(
            f"QPushButton{{padding:1px 3px;color:{t['sched_fg']};font-size:13px}}"
            f"QPushButton:hover{{background:{t['sched_hover']}}}"
        )
        meta.addWidget(schedule)
        meta.addStretch()
        col.addLayout(meta)
        col.addSpacing(28)

        title = QPlainTextEdit(task.title)
        body = QPlainTextEdit(task.body)
        body.setPlaceholderText("添加备注…")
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
            f"QComboBox,QPushButton{{background:{t['chip_bg']};color:{t['chip_fg']};border:0;border-radius:8px;padding:3px 9px}}"
            "QComboBox::drop-down{border:none;width:0px}"
            f"QComboBox:hover,QPushButton:hover{{background:{t['chip_hover']}}}"
            f"QPushButton:checked{{background:{t['accent']};color:white}}"
            f"QComboBox:disabled{{color:{t['disabled_fg']}}}"
            f"QComboBox QAbstractItemView{{color:{t['ink']};background:{t['surface']};selection-background-color:{t['menu_sel_bg']};selection-color:{t['accent']};outline:none}}"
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
        note.addWidget(txt("详细内容", 12, t["muted"], True))
        rule = QFrame()
        rule.setFixedHeight(1)
        rule.setStyleSheet(f"background:{t['rule']}")
        note.addWidget(rule, 1)
        add_chk_btn = QPushButton("+ 清单项")
        add_chk_btn.setAutoDefault(False)
        add_chk_btn.setCursor(Qt.PointingHandCursor)
        add_chk_btn.setFont(font(11))
        add_chk_btn.setStyleSheet(
            f"QPushButton{{padding:2px 8px;border:0;border-radius:7px;background:{t['chip_bg']};color:{t['accent']}}}"
            f"QPushButton:hover{{background:{t['chip_hover']}}}"
        )
        note.addWidget(add_chk_btn)
        col.addLayout(note)
        col.addSpacing(8)

        # Interactive checklist strip synced in real-time with plain-text body lines (- [ ] / ☐)
        checklist_frame = QFrame()
        checklist_frame.setObjectName("checklistCard")
        checklist_frame.setStyleSheet(
            f"QFrame#checklistCard{{background:{t['card']};border:1px solid {t['card_border']};border-radius:10px}}"
        )
        checklist_outer = QVBoxLayout(checklist_frame)
        checklist_outer.setContentsMargins(10, 8, 10, 8)
        checklist_outer.setSpacing(4)
        checklist_frame.hide()
        col.addWidget(checklist_frame)
        col.addSpacing(8)
        col.addWidget(body, 1)
        col.addSpacing(18)

        syncing_checklist = False

        def rebuild_checklist():
            while checklist_outer.count():
                it = checklist_outer.takeAt(0)
                if it.widget():
                    it.widget().deleteLater()
                elif it.layout():
                    while it.layout().count():
                        sub = it.layout().takeAt(0)
                        if sub.widget():
                            sub.widget().deleteLater()
            items = parse_checklist(body.toPlainText())
            if not items:
                checklist_frame.hide()
                return
            done_n = sum(1 for _, chk, _ in items if chk)
            hdr = QHBoxLayout()
            hdr.addWidget(txt(f"子项清单  {done_n}/{len(items)}", 12, t["accent"], True))
            hdr.addStretch()
            checklist_outer.addLayout(hdr)
            for line_idx, checked, label_text in items:
                r = QHBoxLayout()
                r.setSpacing(8)
                cb = QToolButton()
                cb.setFixedSize(18, 18)
                cb.setCursor(Qt.PointingHandCursor)
                if checked:
                    cb.setIcon(icon("tick", "white"))
                    cb.setIconSize(QSize(13, 13))
                    cb.setStyleSheet(
                        f"QToolButton{{border:0;border-radius:5px;background:{t['accent']}}}"
                        f"QToolButton:hover{{background:{t['accent_hover']}}}"
                    )
                else:
                    cb.setStyleSheet(
                        f"QToolButton{{border:1.5px solid {t['circle_border']};border-radius:5px;background:{t['surface']}}}"
                        f"QToolButton:hover{{border-color:{t['accent']};background:{t['circle_hover_bg']}}}"
                    )

                def on_toggle(_, li=line_idx):
                    nonlocal syncing_checklist
                    syncing_checklist = True
                    new_body = toggle_checklist_line(body.toPlainText(), li)
                    body.setPlainText(new_body)
                    syncing_checklist = False
                    rebuild_checklist()
                    dirty()

                cb.clicked.connect(on_toggle)
                lbl = txt(label_text or "（空白项）", 13, t["muted"] if checked else t["ink"])
                if checked:
                    f = lbl.font()
                    f.setStrikeOut(True)
                    lbl.setFont(f)
                lbl.setWordWrap(True)
                r.addWidget(cb)
                r.addWidget(lbl, 1)
                checklist_outer.addLayout(r)
            checklist_frame.show()

        def on_add_checklist_item():
            nonlocal syncing_checklist
            syncing_checklist = True
            cur = body.toPlainText()
            body.setPlainText(append_checklist_item(cur, "新子项"))
            syncing_checklist = False
            rebuild_checklist()
            dirty()
            body.setFocus()

        add_chk_btn.clicked.connect(on_add_checklist_item)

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
        state = txt("", 12, t["muted"])
        buttons.addWidget(state)
        remove = QPushButton("删除")
        remove.setAutoDefault(False)
        remove.setStyleSheet(
            f"QPushButton{{color:{t['hot']};padding:6px 10px}}"
            f"QPushButton:hover{{background:{t['danger_bg']}}}"
        )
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
        def on_body_changed():
            if not syncing_checklist:
                rebuild_checklist()
            infer(body)

        title.textChanged.connect(lambda: infer(title))
        body.textChanged.connect(on_body_changed)
        rebuild_checklist()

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
            self.undo_button.setText("已完成  ·  撤销")
            self.undo_button.show()
            self.undo_timer.start(6500)
        self._prune_popups()
        self.draw()
        self.engine.sync_async()

    def toggle_pin(self, task_id: str) -> None:
        task = self.db.get(task_id)
        if not task:
            return
        self.db.update(task_id, pinned=not task.pinned)
        self.draw()
        self.engine.sync_async()

    def reschedule_task(self, task_id: str, target_date: date) -> None:
        task = self.db.get(task_id)
        if not task:
            return
        if task.due_type == "datetime":
            cur_dt = task.due_local_datetime()
            new_due = datetime.combine(target_date, cur_dt.time() if cur_dt else time(9, 0))
        else:
            new_due = target_date
        self.db.update(task_id, due=new_due)
        self._prune_popups()
        self.draw()
        self.engine.sync_async()

    def delete_task_quick(self, task_id: str) -> None:
        prev = self.db.get(task_id)
        if not prev:
            return
        self.db.soft_delete(task_id)
        self._prune_popups()
        self.draw()
        self.engine.sync_async()
        self.feedback("已移入回收站")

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
        m = make_menu(self)
        m.addAction("剪贴板智能提取 (Ctrl+Shift+V)", self.open_clipboard_import)
        m.addAction("搜索与筛选 (Ctrl+F)", self.toggle_search)
        m.addSeparator()
        m.addAction("多端同步与扫码配对", self.open_sync_dialog)
        m.addAction("数据备份与回收站", self.open_data_tools)
        m.addAction("设置", self.open_prefs)
        m.addSeparator()
        m.addAction("切回浮窗" if self.docked else "置于桌面底层", self.pin)
        m.addAction("打开数据目录", lambda: (self.base.mkdir(exist_ok=True, parents=True), os.startfile(str(self.base))))
        m.addSeparator()
        m.addAction("退出日笺", self.exit_app)
        m.exec(self.more.mapToGlobal(QPoint(-118, 33)))

    def open_clipboard_import(self) -> None:
        raw = QApplication.clipboard().text() or ""
        if not raw.strip():
            self.feedback("剪贴板里还没有文字")
            return
        dlg = ImportTextDialog(self, raw)
        dlg.exec()
        dlg.deleteLater()

    def open_data_tools(self) -> None:
        dlg = DataToolsDialog(self)
        dlg.exec()
        dlg.deleteLater()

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
        self.tray_menu = make_menu(None)
        self.tray_menu.setFont(font(14))
        tm = self.tray_menu
        tm.addAction("显示日笺 (Alt+Shift+D)", self.request_wake)
        tm.addAction("剪贴板智能提取", lambda: (self.restore_window(), self.open_clipboard_import()))
        tm.addAction("多端同步与扫码配对", self.open_sync_dialog)
        tm.addAction("数据备份与回收站", lambda: (self.restore_window(), self.open_data_tools()))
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
        self.search_btn.move(w - 148, 10)
        self.refresh.move(w - 114, 10)
        self.more.move(w - 80, 10)
        self.exitbtn.move(w - 46, 10)
        self.date_hint.setGeometry(18, h - 94, w - 69, 28)
        self.drop_date.setGeometry(w - 48, h - 94, 28, 28)
        t = THEME
        if self.found:
            self.date_hint.setText("  " + self.found.label)
            self.date_hint.setStyleSheet(
                f"QPushButton{{padding:0;text-align:left;border:none;border-radius:8px;background:{t['date_hint_bg']};color:"
                + (t["manual_warn"] if self.found.manual else t["accent"])
                + f"}} QPushButton:hover{{background:{t['date_hint_hover']};}}"
            )
        self.date_hint.setVisible(bool(self.found))
        self.drop_date.setVisible(bool(self.found))
        search_h = 64 if self.search_open else 0
        if self.search_open:
            self.search_panel.setGeometry(18, 148, w - 36, 58)
        self.scroll.setGeometry(16, 153 + search_h, w - 32, max(80, h - 224 - search_h - (34 if self.found else 0)))
        self.undo_button.setGeometry(w - 129, 51, 108, 30)
        self.tip.setGeometry(17, h - 132, w - 34, 32)
        self.entry.setGeometry(33, h - 55, w - 137, 36)
        self.clock.move(w - 94, h - 52)
        self.send.move(w - 58, h - 52)

    def resizeEvent(self, e):
        if hasattr(self, "send"):
            self.arrange()

    def paintEvent(self, e):
        t = THEME
        p = QPainter(self)
        p.setRenderHint(QPainter.Antialiasing)
        path = QPainterPath()
        path.addRoundedRect(QRectF(0.5, 0.5, self.width() - 1, self.height() - 1), 19, 19)
        p.setClipPath(path)
        p.fillPath(path, QColor(t["bg"]))
        p.save()
        p.scale(self.width() / 372, 1)
        scene(p)
        p.restore()
        d = date.today()
        p.setPen(QColor(t["ink"]))
        p.setFont(font(16, True))
        p.drawText(21, 32, "日笺")
        p.setFont(font(26, True))
        p.drawText(20, 84, f"{d.month}月{d.day}日")
        p.setPen(QColor(t["header_sub"]))
        p.setFont(font(13))
        p.drawText(22, 111, "星期" + "一二三四五六日"[d.weekday()] + f"    {self.visible_count} 项待办")
        p.setPen(Qt.NoPen)
        p.setBrush(QColor(t["hot"] if self.err else t["status_ok"]))
        p.drawEllipse(pt(68, 26), 3, 3)
        p.setPen(QColor(t["hot"] if self.err else t["header_status"]))
        p.setFont(font(11))
        p.drawText(77, 31, QFontMetrics(font(11)).elidedText(self.msg, Qt.ElideRight, self.width() - 195))
        p.setPen(stroke(t["border"], 1))
        p.setBrush(QColor(t["input_bg"]))
        p.drawRoundedRect(QRectF(17, self.height() - 60, self.width() - 34, 46), 14, 14)
        p.setBrush(Qt.NoBrush)
        p.setPen(stroke(t["window_border"], 1))
        p.drawPath(path)


def run_self_test(win: BayV2) -> None:
    app = QApplication.instance()
    win.show()
    win.pref["sound"] = False
    t1 = win.db.create(
        "自测提醒任务",
        due=datetime.now() - timedelta(seconds=5),
        body="- [ ] 准备汇报材料\n- [x] 核对图表数据",
        pinned=True,
        priority=1,
    )
    t2 = win.db.create("自测纯日期任务", due=date(2027, 1, 6))

    # 1. Checklist parse & toggle
    chk = parse_checklist(t1.body)
    assert len(chk) == 2 and chk[0][1] is False and chk[1][1] is True
    toggled = toggle_checklist_line(t1.body, 0)
    assert parse_checklist(toggled)[0][1] is True

    # 2. Shared text smart extract (incl. salutation & structured notice)
    st, sb, sd, _ = parse_shared_text("【通知】明天下午3点开组会\n请大家带上本周进度与实验结果")
    assert "开组会" in st and "实验结果" in sb and isinstance(sd, datetime) and sd.hour == 15
    st2, sb2, sd2, _ = parse_shared_text("各位同学：\n本周四下午3点在A302会议室开组会，请提前准备PPT")
    assert "各位同学" not in st2 and "开组会" in st2 and isinstance(sd2, datetime) and sd2.hour == 15 and "各位同学" in sb2
    st3, sb3, sd3, _ = parse_shared_text("【会议通知】\n主题：项目阶段复盘\n时间：2027年1月8日 14:30\n地点：A302")
    assert st3 == "项目阶段复盘" and isinstance(sd3, datetime) and (sd3.year, sd3.month, sd3.day, sd3.hour, sd3.minute) == (2027, 1, 8, 14, 30) and "A302" in sb3

    # 2b. Quick pin & reschedule preserving time-of-day
    win.toggle_pin(t1.id)
    assert win.db.get(t1.id).pinned is False
    win.toggle_pin(t1.id)
    assert win.db.get(t1.id).pinned is True
    orig_dt = win.db.get(t1.id).due_local_datetime()
    target_d = date.today() + timedelta(days=3)
    win.reschedule_task(t1.id, target_d)
    new_dt = win.db.get(t1.id).due_local_datetime()
    assert new_dt.date() == target_d and (new_dt.hour, new_dt.minute) == (orig_dt.hour, orig_dt.minute)
    win.db.update(t1.id, due=datetime.now() - timedelta(seconds=5))

    # 2c. Theme switching (dark -> light)
    win.layout_for({**win.pref, "theme": "dark"})
    assert THEME["dark"] is True
    win.layout_for({**win.pref, "theme": "light"})
    assert THEME["dark"] is False

    # 2d. Regression: rapid local edits + self-echo must NOT create fake conflict copies
    t_echo = win.db.create("回显自测", body="- [ ] 子项1")
    v1_snap = TaskRecord(**win.db.get(t_echo.id).__dict__)
    assert v1_snap.version == 1 and v1_snap.base_version == 0
    win.db.update(t_echo.id, body="")
    after_v2 = win.db.get(t_echo.id)
    assert after_v2.version == 2 and after_v2.base_version == 0 and after_v2.dirty is True
    win.db.mark_synced(t_echo.id, 1)
    after_ack = win.db.get(t_echo.id)
    assert after_ack.version == 2 and after_ack.base_version == 1 and after_ack.dirty is True
    assert win.db.apply_remote(v1_snap) is False
    assert all("冲突副本" not in x.title for x in win.db.list_active())
    assert win.db.get(t_echo.id).body == ""
    other_remote = TaskRecord(
        id=t_echo.id,
        title="回显自测",
        body="来自另一台设备的并发修改",
        version=2,
        base_version=2,
        dirty=False,
        updated_millis=after_ack.updated_millis + 1000,
        device_id="other-dev-xyz",
    )
    assert win.db.apply_remote(other_remote) is True
    copies = [x for x in win.db.list_active() if "冲突副本" in x.title]
    assert len(copies) == 1
    win.db.soft_delete(t_echo.id)
    win.db.soft_delete(copies[0].id)

    # 3. Search & filter
    win.draw()
    app.processEvents()
    assert win.visible_count == 2
    win.open_search()
    win.search_input.setText("纯日期")
    app.processEvents()
    win.close_search()

    # 4. Soft-delete, trash restore, JSON & ICS export/import roundtrip
    del_before = len(win.db.list_deleted())
    win.db.soft_delete(t2.id)
    assert len(win.db.list_deleted()) == del_before + 1
    win.db.restore(t2.id)
    assert len(win.db.list_deleted()) == del_before
    exported_json = win.db.export_json()
    exported_ics = win.db.export_ics()
    assert "BEGIN:VCALENDAR" in exported_ics and "自测纯日期任务" in exported_ics
    added, updated = win.db.import_json(exported_json)
    assert added == 0 and updated == 2

    # 5. ReminderToast non-focus card & complete button
    win.alarm()
    app.processEvents()
    assert len(win.popups) == 1
    card = next(iter(win.popups.values()))
    card.grab().save("v2_toast.png")
    next(b for b in card.buttons() if b.text() == "完成").click()
    app.processEvents()
    assert len(win.popups) == 0 and win.visible_count == 1

    # 6. PrefsDialog visual instantiation
    prefs_dlg = PrefsDialog(win, DEFAULTS, lambda _d: True)
    prefs_dlg.adjustSize()
    prefs_dlg.show()
    app.processEvents()
    prefs_dlg.grab().save("v2_prefs.png")
    prefs_dlg.close()
    prefs_dlg.deleteLater()

    # 7. QR code rendering
    pix = render_qr_pixmap('{"v":2,"mode":"relay","server":"https://example.com","pair_id":"p1","pair_key":"k1"}', 220)
    assert not pix.isNull() and pix.width() >= 200

    pathlib.Path("tested_v2.txt").write_text("OK", encoding="utf8")
    win.exit_app()


def run_capture_demo(win: BayV2, out_dir: pathlib.Path) -> None:
    """Render sanitized light + dark demo screenshots (100% synthetic tasks) for visual QA."""
    app = QApplication.instance()
    out_dir.mkdir(parents=True, exist_ok=True)
    win.pref["sound"] = False
    win.msg = "实时已连接"
    now = datetime.now()
    today = date.today()
    win.db.create(
        "准备项目周会演示文稿",
        due=datetime.combine(today, time(19, 30)),
        body="- [x] 整理本周核心进展与指标\n- [x] 更新跨端同步架构图\n- [ ] 核对下周发布里程碑\n- [ ] 导出 PDF 备份",
        pinned=True,
        priority=1,
    )
    win.db.create(
        "提交开源版本发布说明",
        due=datetime.combine(today + timedelta(days=1), time(10, 0)),
        body="同步检查更新日志与多平台校验摘要。",
        priority=5,
    )
    win.db.create("整理阅读笔记与代码清单", due=today + timedelta(days=3))
    win.db.create("购买书房台灯与电源插排")
    t_done = win.db.create("完成端到端加密协议单测", due=today)
    win.db.toggle_complete(t_done.id)

    # Light mode shots
    win.layout_for({**win.pref, "theme": "light"})
    win.show()
    app.processEvents()
    rows = win.findChildren(Row)
    if rows:
        rows[0]._hovered = True
        rows[0].update()
        app.processEvents()
    win.grab().save(str(out_dir / "windows-light-main.png"))

    m_light = make_menu(win)
    for lbl in ("置顶", "改到今天", "改到明天", "改到下周一", "复制标题", "删除"):
        if lbl in ("改到今天", "复制标题", "删除"):
            m_light.addSeparator()
        m_light.addAction(lbl)
    m_light.move(win.x() + 140, win.y() + 210)
    m_light.show()
    app.processEvents()
    m_light.grab().save(str(out_dir / "windows-light-menu.png"))
    m_light.close()
    m_light.deleteLater()

    prefs_light = PrefsDialog(win, DEFAULTS, lambda _d: True)
    prefs_light.adjustSize()
    prefs_light.show()
    app.processEvents()
    prefs_light.grab().save(str(out_dir / "windows-light-prefs.png"))
    prefs_light.close()
    prefs_light.deleteLater()

    # Dark mode shots
    win.pref["theme"] = "dark"
    win.layout_for({**win.pref, "theme": "dark"})
    app.processEvents()
    rows = win.findChildren(Row)
    if rows:
        rows[0]._hovered = True
        rows[0].update()
        app.processEvents()
    win.grab().save(str(out_dir / "windows-dark-main.png"))

    m_dark = make_menu(win)
    for lbl in ("置顶", "改到今天", "改到明天", "改到下周一", "复制标题", "删除"):
        if lbl in ("改到今天", "复制标题", "删除"):
            m_dark.addSeparator()
        m_dark.addAction(lbl)
    m_dark.move(win.x() + 140, win.y() + 210)
    m_dark.show()
    app.processEvents()
    m_dark.grab().save(str(out_dir / "windows-dark-menu.png"))
    m_dark.close()
    m_dark.deleteLater()

    prefs_dark = PrefsDialog(win, DEFAULTS, lambda _d: True)
    prefs_dark.adjustSize()
    prefs_dark.show()
    app.processEvents()
    prefs_dark.grab().save(str(out_dir / "windows-dark-prefs.png"))
    prefs_dark.close()
    prefs_dark.deleteLater()

    # Dark mode ReminderToast card
    t_due = win.db.create("晚间技术复盘会议", due=now - timedelta(seconds=5), pinned=False)
    win.alarm()
    app.processEvents()
    if win.popups:
        card = next(iter(win.popups.values()))
        card.grab().save(str(out_dir / "windows-dark-toast.png"))
        card.close()
    win.db.soft_delete(t_due.id)

    # Dark mode Detail Paper with interactive checklist
    first_id = win.db.list_active()[0].id
    QTimer.singleShot(
        250,
        lambda: (
            win.paper.grab().save(str(out_dir / "windows-dark-detail.png")) if win.paper else None,
            win.paper.accept() if win.paper else None,
            win.exit_app(),
        ),
    )
    win.open_details(first_id)


def main() -> None:
    capture_dir = None
    if "--capture-demo" in sys.argv:
        idx = sys.argv.index("--capture-demo")
        capture_dir = pathlib.Path(sys.argv[idx + 1]) if idx + 1 < len(sys.argv) else pathlib.Path("demo_shots")
    demo = "--demo" in sys.argv or "--self-test" in sys.argv or capture_dir is not None
    app = QApplication(sys.argv)
    app.setStyle("Fusion")
    app.setFont(font(14))
    set_theme_mode("system")
    app.setStyleSheet(app_stylesheet())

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
            QMessageBox.warning(None, "日笺", "日笺已在运行，请查看系统托盘。")
            sys.exit(1)

    win = BayV2(base, demo_mode=demo)
    win.setup_tray()

    hotkey_filter = None
    if not demo and sys.platform == "win32":
        try:
            # Register global hotkey Alt+Shift+D (MOD_ALT=1 | MOD_SHIFT=4, VK_D=0x44)
            if ctypes.windll.user32.RegisterHotKey(None, GlobalHotkeyFilter.HOTKEY_ID, 0x0001 | 0x0004, 0x44):
                hotkey_filter = GlobalHotkeyFilter(win.request_wake)
                app.installNativeEventFilter(hotkey_filter)
                app.aboutToQuit.connect(lambda: ctypes.windll.user32.UnregisterHotKey(None, GlobalHotkeyFilter.HOTKEY_ID))
        except Exception:
            pass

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

    if capture_dir is not None:
        QTimer.singleShot(150, lambda: run_capture_demo(win, capture_dir))
        sys.exit(app.exec())

    win.show()
    if not demo:
        QTimer.singleShot(200, win, win.start_visible)
    sys.exit(app.exec())


if __name__ == "__main__":
    main()
