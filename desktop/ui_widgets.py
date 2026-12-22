"""Reusable Bay UI primitives, light/dark themes, Picker, Paper detail canvas, and Prefs dialog."""
from __future__ import annotations

import random
import sys
import winreg
from datetime import date, datetime, time

from PySide6.QtCore import QDate, QPoint, QPointF, QRectF, QSize, Qt, Signal
from PySide6.QtGui import (
    QColor,
    QFont,
    QIcon,
    QKeySequence,
    QLinearGradient,
    QPainter,
    QPainterPath,
    QPen,
    QPixmap,
    QRadialGradient,
    QShortcut,
)
from PySide6.QtWidgets import (
    QAbstractButton,
    QAbstractItemView,
    QComboBox,
    QDialog,
    QFrame,
    QGridLayout,
    QHBoxLayout,
    QLabel,
    QListView,
    QListWidget,
    QListWidgetItem,
    QMenu,
    QPushButton,
    QSizeGrip,
    QSlider,
    QStackedWidget,
    QTabBar,
    QToolButton,
    QVBoxLayout,
    QWidget,
)

PALETTES: dict[str, dict] = {
    "light": {
        "dark": False,
        "bg": "#FBFDFE",
        "surface": "#FFFFFF",
        "card": "#F3F8FA",
        "card_border": "#DCEAF0",
        "ink": "#18354C",
        "accent": "#146C80",
        "accent_hover": "#0E5566",
        "muted": "#577080",
        "hot": "#B54D37",
        "danger": "#BE453D",
        "danger_hover": "#9D3831",
        "danger_bg": "#FDEBE6",
        "danger_bg_hover": "#F8D5CC",
        "chip_bg": "#EAF3F5",
        "chip_hover": "#D8EDF1",
        "chip_fg": "#215B69",
        "input_bg": "#EFF5F8",
        "search_bg": "#F3F9FB",
        "border": "#D5E5EB",
        "input_border": "#D0DFE7",
        "divider": "#E9EFF1",
        "sep": "#E4EDF0",
        "rule": "#DFEBEF",
        "status_ok": "#1F897E",
        "completed_check": "#72A9AD",
        "completed_check_hover": "#317E89",
        "completed_text": "rgba(40,70,87,142)",
        "pinned": "#126E78",
        "circle_border": "#8FAEBB",
        "circle_hover_bg": "#DAF0F1",
        "hover_bg": "#EBF5F8",
        "hover_border": "#D2E6EC",
        "date_hint_bg": "#E4F2F3",
        "date_hint_hover": "#CFE7EB",
        "today_fill": "#DEF0F2",
        "day_hover_bg": "#D5EBEF",
        "day_hover_fg": "#135C6D",
        "out_month": "#879DA9",
        "disabled_bg": "#EDF3F5",
        "disabled_fg": "#69818A",
        "time_active_bg": "#D9EEF1",
        "time_active_fg": "#105F72",
        "header_sub": "#3A6173",
        "header_status": "#426477",
        "sheet_border": "#BCD5DC",
        "paper_border": "#C2DCE3",
        "window_border": "#90BCCFD8",
        "switch_off": "#BCCCD1",
        "scroll_handle": "#C6D9DF",
        "slider_groove": "#D6E5EB",
        "slider_sub": "#42949D",
        "manual_warn": "#A0472B",
        "badge_bg": "#E4F2F4",
        "badge_fg": "#1A6B7C",
        "toast_bg": "#18354C",
        "toast_fg": "#FFFFFF",
        "tool_hover": "#3D92B02A",
        "tab_fg": "#4B6B7D",
        "tab_bg": "#EAF2F5",
        "tab_hover": "#DCECEF",
        "menu_sel_bg": "#DFEFF4",
        "tooltip_bg": "#F5FBFC",
        "tooltip_fg": "#16384B",
        "tooltip_border": "#C6DFE5",
        "paper_wash": "#EFF8FB",
        "paper_top": "#E5F4F8",
        "paper_div": "#DDE9ED",
        "sched_fg": "#26566B",
        "sched_hover": "#CEE6ED",
        "copy_fg": "#497382",
        "choice_arrow": "#346579",
        "hist_fg": "#526F80",
        "hist_hover": "#E9F3F5",
        "overlay": "rgba(20,47,57,28)",
    },
    "dark": {
        "dark": True,
        "bg": "#0F1B24",
        "surface": "#162530",
        "card": "#152530",
        "card_border": "#243B4B",
        "ink": "#E5F1F6",
        "accent": "#39A8B8",
        "accent_hover": "#4BC0D0",
        "muted": "#8AA5B5",
        "hot": "#EE7A64",
        "danger": "#D95A52",
        "danger_hover": "#B8453E",
        "danger_bg": "#3A2124",
        "danger_bg_hover": "#4F292E",
        "chip_bg": "#1A2E3B",
        "chip_hover": "#233C4D",
        "chip_fg": "#A6DBE6",
        "input_bg": "#162632",
        "search_bg": "#14232E",
        "border": "#263E4E",
        "input_border": "#2B4454",
        "divider": "#1D313F",
        "sep": "#1E3240",
        "rule": "#213746",
        "status_ok": "#3BC2B0",
        "completed_check": "#387882",
        "completed_check_hover": "#47939F",
        "completed_text": "#7893A3",
        "pinned": "#56C8D6",
        "circle_border": "#537284",
        "circle_hover_bg": "#1D3D4A",
        "hover_bg": "#182C39",
        "hover_border": "#2A485B",
        "date_hint_bg": "#1A3440",
        "date_hint_hover": "#234554",
        "today_fill": "#1A3E4A",
        "day_hover_bg": "#214654",
        "day_hover_fg": "#8AE0EC",
        "out_month": "#536D7C",
        "disabled_bg": "#15242F",
        "disabled_fg": "#5D7787",
        "time_active_bg": "#1C404E",
        "time_active_fg": "#7FD6E4",
        "header_sub": "#A6C3D2",
        "header_status": "#93B3C4",
        "sheet_border": "#2A4454",
        "paper_border": "#2C4758",
        "window_border": "#883A5D70",
        "switch_off": "#365060",
        "scroll_handle": "#345263",
        "slider_groove": "#243B4A",
        "slider_sub": "#39A8B8",
        "manual_warn": "#F08C6A",
        "badge_bg": "#193340",
        "badge_fg": "#75CBD8",
        "toast_bg": "#213B4B",
        "toast_fg": "#EFF7FA",
        "tool_hover": "#384BC0D0",
        "tab_fg": "#93B0C0",
        "tab_bg": "#162834",
        "tab_hover": "#1F3645",
        "menu_sel_bg": "#1E3947",
        "tooltip_bg": "#162733",
        "tooltip_fg": "#E5F1F6",
        "tooltip_border": "#2A4454",
        "paper_wash": "#0F1B24",
        "paper_top": "#132638",
        "paper_div": "#1F3443",
        "sched_fg": "#8FD3E0",
        "sched_hover": "#1D3846",
        "copy_fg": "#7EC6D4",
        "choice_arrow": "#78A3B5",
        "hist_fg": "#8AA5B5",
        "hist_hover": "#1A2E3B",
        "overlay": "rgba(5,12,18,120)",
    },
}

THEME: dict = dict(PALETTES["light"])
ink = THEME["ink"]
accent = THEME["accent"]
muted = THEME["muted"]
bg = THEME["bg"]
hot = THEME["hot"]


def is_windows_dark() -> bool:
    if sys.platform != "win32":
        return False
    try:
        key_path = r"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize"
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, key_path) as key:
            val, _ = winreg.QueryValueEx(key, "AppsUseLightTheme")
            return int(val) == 0
    except OSError:
        return False


def set_theme_mode(mode: str) -> str:
    global ink, accent, muted, bg, hot
    if mode == "dark":
        resolved = "dark"
    elif mode == "light":
        resolved = "light"
    else:
        resolved = "dark" if is_windows_dark() else "light"
    THEME.clear()
    THEME.update(PALETTES[resolved])
    ink = THEME["ink"]
    accent = THEME["accent"]
    muted = THEME["muted"]
    bg = THEME["bg"]
    hot = THEME["hot"]
    return resolved


def app_stylesheet() -> str:
    t = THEME
    return (
        f"QToolTip {{background:{t['tooltip_bg']};color:{t['tooltip_fg']};border:1px solid {t['tooltip_border']};padding:4px 7px;border-radius:6px}}"
        f"QDialog,QMessageBox,QMenu {{background:{t['bg']};color:{t['ink']};}}"
        f"QLabel {{background:transparent;color:{t['ink']}}}"
        f"QMenu {{padding:5px;border:1px solid {t['border']};border-radius:10px}}"
        f"QMenu::item {{padding:8px 17px;border-radius:6px;color:{t['ink']}}}"
        f"QMenu::item:selected {{background:{t['menu_sel_bg']};color:{t['accent']}}}"
        f"QMenu::separator {{height:1px;background:{t['divider']};margin:4px 8px}}"
        f"QLineEdit,QComboBox,QDateTimeEdit,QPushButton {{padding:7px 12px;border:1px solid {t['input_border']};border-radius:8px;color:{t['ink']};background:{t['surface']}}}"
        f"QPushButton:hover {{background:{t['hover_bg']};border-color:{t['sheet_border']}}}"
        f"QPushButton:disabled {{color:{t['disabled_fg']};background:{t['disabled_bg']};border-color:{t['divider']}}}"
        f"QPushButton#primary {{background:{t['accent']};color:white;border:0;padding:8px 16px}}"
        f"QPushButton#primary:hover {{background:{t['accent_hover']}}}"
        f"QPushButton#danger {{background:{t['danger']};color:white;border:0;padding:8px 16px}}"
        f"QPushButton#danger:hover {{background:{t['danger_hover']}}}"
        f"QLineEdit:focus,QDateTimeEdit:focus,QComboBox:focus {{border-color:{t['accent']}}}"
        f"QComboBox QAbstractItemView {{background:{t['surface']};color:{t['ink']};border:1px solid {t['sheet_border']};selection-background-color:{t['menu_sel_bg']};selection-color:{t['accent']};outline:none;padding:3px}}"
    )


def menu_stylesheet() -> str:
    t = THEME
    return (
        f"QMenu{{background-color:{t['surface']};color:{t['ink']};border:1px solid {t['sheet_border']};border-radius:10px;padding:5px}}"
        f"QMenu::item{{background:transparent;color:{t['ink']};padding:7px 16px;border-radius:6px}}"
        f"QMenu::item:selected{{background-color:{t['menu_sel_bg']};color:{t['accent']}}}"
        f"QMenu::separator{{height:1px;background:{t['divider']};margin:4px 8px}}"
    )


def make_menu(parent=None) -> QMenu:
    m = QMenu(parent)
    m.setWindowFlags(m.windowFlags() | Qt.FramelessWindowHint | Qt.NoDropShadowWindowHint)
    m.setAttribute(Qt.WA_TranslucentBackground, True)
    m.setFont(font(13))
    m.setStyleSheet(menu_stylesheet())
    return m


def font(sz: int, b: bool = False) -> QFont:
    f = QFont("Microsoft YaHei UI")
    f.setHintingPreference(QFont.PreferNoHinting)
    f.setStyleStrategy(QFont.PreferAntialias | QFont.NoSubpixelAntialias)
    f.setPixelSize(sz)
    f.setWeight(QFont.Weight.Bold if b else QFont.Weight.Normal)
    return f


def stroke(c: str, n: float = 1.5) -> QPen:
    return QPen(QColor(c), n, Qt.SolidLine, Qt.RoundCap, Qt.RoundJoin)


pt = QPointF


def shape(p: QPainter, c: str, pts: list[tuple[float, float]]) -> None:
    p.setPen(Qt.NoPen)
    p.setBrush(QColor(c))
    p.drawPolygon([pt(*i) for i in pts])


def grad(x: float, y: float, stops: list[tuple[float, str]]) -> QLinearGradient:
    g = QLinearGradient(0, 0, x, y)
    for pos, c in stops:
        g.setColorAt(pos, QColor(c))
    return g


def scene_day(p: QPainter) -> None:
    day_bg = PALETTES["light"]["bg"]
    p.fillRect(0, 0, 372, 157, grad(0, 157, [(0, "#C9E8F2"), (0.45, "#F0F7F5"), (0.68, "#FFEACA"), (1, day_bg)]))
    p.setPen(Qt.NoPen)
    glow = QRadialGradient(264, 81, 58)
    glow.setColorAt(0, QColor("#FFF2C6"))
    glow.setColorAt(1, QColor(255, 231, 183, 0))
    p.setBrush(glow)
    p.drawEllipse(pt(264, 81), 58, 58)
    p.setBrush(QColor("#FFB476"))
    p.drawEllipse(pt(264, 81), 18, 18)
    rng = random.Random(71)

    def ridge(nodes, y, color):
        poly = [(nodes[0][0], y)]
        for (x1, y1), (x2, y2) in zip(nodes, nodes[1:]):
            for x in range(x1, x2, 2):
                t = (x - x1) / (x2 - x1)
                poly.append((x, y1 + (y2 - y1) * t + rng.uniform(-0.85, 0.85)))
        shape(p, color, poly + [(nodes[-1][0], y)])

    ridge([(0, 104), (74, 101), (125, 94), (144, 97), (172, 85), (183, 87), (207, 76), (223, 83), (238, 83), (264, 96), (304, 84), (332, 70), (344, 73), (372, 55)], 109, "#B4D3D6")
    ridge([(0, 108), (111, 106), (159, 98), (177, 94), (199, 96), (212, 89), (224, 92), (259, 103), (286, 101), (311, 89), (330, 91), (372, 70)], 108, "#81B8C4")
    p.fillRect(0, 104, 372, 53, grad(0, 157, [(0.66, "#7CBCCA"), (0.8, "#B4DADE"), (1, day_bg)]))
    for _ in range(69):
        rx = rng.randrange(0, 370)
        ry = rng.randrange(105, 143)
        p.setPen(stroke("#70FFFFFF", rng.uniform(0.5, 1.4)))
        p.drawLine(pt(rx, ry), pt(rx + rng.randrange(4, 29), ry))
    for i in range(16):
        ry = 105 + i * 1.9
        rx = 264 + rng.uniform(-8, 8)
        d = rng.uniform(2, 15)
        p.setPen(stroke("#FFF2CB", 1.4))
        p.drawLine(pt(rx - d, ry), pt(rx + d, ry))
    ridge([(289, 110), (310, 104), (321, 102), (337, 93), (352, 92), (372, 80)], 111, "#387E90")
    ridge([(312, 115), (326, 110), (341, 108), (361, 98), (372, 97)], 116, "#20586C")
    p.fillRect(0, 0, 196, 156, grad(196, 0, [(0, "#EFF8FB"), (0.52, "#E2EFF8FB"), (1, "#00EFF8FB")]))
    shape(p, "#FFFFFF", [(219, 91), (219, 119), (206, 119)])
    shape(p, "#FFFDF0", [(221, 97), (221, 119), (231, 119)])
    shape(p, "#24566C", [(203, 121), (234, 121), (229, 125), (209, 125)])
    p.setPen(stroke("#458699", 1))
    p.drawLine(220, 91, 220, 120)
    p.setBrush(Qt.NoBrush)
    p.setPen(stroke("#386377", 1.35))
    for gx, gy, a in [(187, 57, 6), (207, 47, 4), (218, 60, 3)]:
        path = QPainterPath(pt(gx - a, gy - a * 0.4))
        path.quadTo(gx - 2, gy - 2, gx, gy + 1)
        path.quadTo(gx + 2, gy - 3, gx + a, gy - a * 0.7)
        p.drawPath(path)
    p.fillRect(0, 125, 372, 33, grad(0, 157, [(0.8, "#00FBFDFE"), (1, day_bg)]))


def scene_night(p: QPainter) -> None:
    night_bg = PALETTES["dark"]["bg"]
    p.fillRect(0, 0, 372, 157, grad(0, 157, [(0, "#0A1622"), (0.45, "#132638"), (0.72, "#1B3548"), (1, night_bg)]))
    rng = random.Random(71)
    p.setPen(Qt.NoPen)
    for _ in range(22):
        sx = rng.randrange(140, 366)
        sy = rng.randrange(8, 68)
        sr = rng.uniform(0.6, 1.25)
        alpha = rng.randrange(70, 191)
        p.setBrush(QColor(225, 240, 250, alpha))
        p.drawEllipse(pt(sx, sy), sr, sr)

    glow = QRadialGradient(264, 81, 56)
    glow.setColorAt(0, QColor("#55DDF0FA"))
    glow.setColorAt(1, QColor(221, 240, 250, 0))
    p.setBrush(glow)
    p.drawEllipse(pt(264, 81), 56, 56)
    p.setBrush(QColor("#EAF4FA"))
    p.drawEllipse(pt(264, 81), 16.5, 16.5)

    def ridge(nodes, y, color):
        poly = [(nodes[0][0], y)]
        for (x1, y1), (x2, y2) in zip(nodes, nodes[1:]):
            for x in range(x1, x2, 2):
                t = (x - x1) / (x2 - x1)
                poly.append((x, y1 + (y2 - y1) * t + rng.uniform(-0.85, 0.85)))
        shape(p, color, poly + [(nodes[-1][0], y)])

    ridge([(0, 104), (74, 101), (125, 94), (144, 97), (172, 85), (183, 87), (207, 76), (223, 83), (238, 83), (264, 96), (304, 84), (332, 70), (344, 73), (372, 55)], 109, "#1E3A4A")
    ridge([(0, 108), (111, 106), (159, 98), (177, 94), (199, 96), (212, 89), (224, 92), (259, 103), (286, 101), (311, 89), (330, 91), (372, 70)], 108, "#183040")
    p.fillRect(0, 104, 372, 53, grad(0, 157, [(0.66, "#153042"), (0.8, "#122634"), (1, night_bg)]))
    for _ in range(60):
        rx = rng.randrange(0, 370)
        ry = rng.randrange(105, 143)
        p.setPen(stroke("#309CC8DA", rng.uniform(0.5, 1.25)))
        p.drawLine(pt(rx, ry), pt(rx + rng.randrange(4, 24), ry))
    for i in range(16):
        ry = 105 + i * 1.9
        rx = 264 + rng.uniform(-8, 8)
        d = rng.uniform(2, 14)
        p.setPen(stroke("#88CFE8F2", 1.35))
        p.drawLine(pt(rx - d, ry), pt(rx + d, ry))
    ridge([(289, 110), (310, 104), (321, 102), (337, 93), (352, 92), (372, 80)], 111, "#112534")
    ridge([(312, 115), (326, 110), (341, 108), (361, 98), (372, 97)], 116, "#0B1A26")
    p.fillRect(0, 0, 196, 156, grad(196, 0, [(0, "#0F1B24"), (0.52, "#DF0F1B24"), (1, "#000F1B24")]))
    shape(p, "#B9D5E0", [(219, 91), (219, 119), (206, 119)])
    shape(p, "#8FB6C6", [(221, 97), (221, 119), (231, 119)])
    shape(p, "#091722", [(203, 121), (234, 121), (229, 125), (209, 125)])
    p.setPen(stroke("#4D7A8E", 1))
    p.drawLine(220, 91, 220, 120)
    p.setBrush(Qt.NoBrush)
    p.setPen(stroke("#5F879B", 1.3))
    for gx, gy, a in [(187, 57, 6), (207, 47, 4), (218, 60, 3)]:
        path = QPainterPath(pt(gx - a, gy - a * 0.4))
        path.quadTo(gx - 2, gy - 2, gx, gy + 1)
        path.quadTo(gx + 2, gy - 3, gx + a, gy - a * 0.7)
        p.drawPath(path)
    p.fillRect(0, 125, 372, 33, grad(0, 157, [(0.8, "#000F1B24"), (1, night_bg)]))


def scene(p: QPainter) -> None:
    if THEME["dark"]:
        scene_night(p)
    else:
        scene_day(p)


def icon(name: str, col: str | None = None) -> QIcon:
    col = THEME["ink"] if col is None else col
    pix = QPixmap(48, 48)
    pix.fill(Qt.transparent)
    p = QPainter(pix)
    p.setRenderHint(QPainter.Antialiasing)
    p.scale(2, 2)
    p.setPen(stroke(col, 1.8))
    line = p.drawLine
    if name == "tick":
        line(5, 12, 10, 17)
        line(10, 17, 19, 7)
    elif name == "more":
        p.setBrush(QColor(col))
        p.setPen(Qt.NoPen)
        for x in (5, 12, 19):
            p.drawEllipse(pt(x, 12), 1.65, 1.65)
    elif name == "close":
        line(6, 6, 18, 18)
        line(6, 18, 18, 6)
    elif name == "time":
        p.drawEllipse(pt(12, 12), 8.5, 8.5)
        line(12, 7, 12, 12)
        line(12, 12, 16, 14)
    elif name == "send":
        line(12, 5, 12, 19)
        line(5, 12, 12, 5)
        line(19, 12, 12, 5)
    elif name == "loop":
        p.drawRoundedRect(QRectF(4, 6, 16, 12), 4, 4)
        line(14, 3, 17, 6)
        line(14, 9, 17, 6)
        line(10, 15, 7, 18)
        line(10, 21, 7, 18)
    elif name == "sync":
        p.drawArc(QRectF(4, 4, 16, 16), 10 * 16, 146 * 16)
        p.drawArc(QRectF(4, 4, 16, 16), 190 * 16, 146 * 16)
        line(4, 5, 4, 10)
        line(4, 10, 9, 10)
        line(20, 19, 20, 14)
        line(20, 14, 15, 14)
    elif name == "search":
        p.drawEllipse(pt(10.5, 10.5), 6.2, 6.2)
        line(15, 15, 20, 20)
    elif name == "clip":
        p.drawRoundedRect(QRectF(5, 5, 14, 16), 3, 3)
        p.drawRoundedRect(QRectF(8.5, 2.5, 7, 4), 1.5, 1.5)
        line(8.5, 11, 15.5, 11)
        line(8.5, 15, 13.5, 15)
    elif name == "note":
        p.drawRoundedRect(QRectF(5, 3.5, 14, 17), 2.5, 2.5)
        line(8.5, 9, 15.5, 9)
        line(8.5, 13.5, 13.5, 13.5)
    p.end()
    return QIcon(pix)


def build_app_icon() -> QIcon:
    appicon = QPixmap(128, 128)
    appicon.fill(Qt.transparent)
    p = QPainter(appicon)
    p.setRenderHint(QPainter.Antialiasing)
    path = QPainterPath()
    path.addRoundedRect(QRectF(0, 0, 128, 128), 29, 29)
    p.setClipPath(path)
    p.fillPath(path, QColor(PALETTES["light"]["accent"]))
    p.setPen(Qt.NoPen)
    p.setBrush(QColor("#FFBD80"))
    p.drawEllipse(pt(88, 39), 18, 18)
    shape(p, "#FFFFFF", [(59, 20), (59, 84), (23, 84)])
    shape(p, "#D9F0F3", [(65, 45), (65, 84), (99, 84)])
    shape(p, "#FFFFFF", [(16, 91), (109, 91), (96, 103), (30, 103)])
    p.end()
    return QIcon(appicon)


def render_qr_pixmap(payload: str, size: int = 236) -> QPixmap:
    import segno

    qr = segno.make(payload, error="m")
    matrix = list(qr.matrix)
    n = len(matrix)
    quiet = 3
    total = n + quiet * 2
    scale = max(3, size // total)
    dim = total * scale
    pix = QPixmap(dim, dim)
    pix.fill(QColor("#FFFFFF"))
    p = QPainter(pix)
    p.setPen(Qt.NoPen)
    p.setBrush(QColor(PALETTES["light"]["ink"]))
    for r, row in enumerate(matrix):
        for c, bit in enumerate(row):
            if bit:
                p.drawRect((c + quiet) * scale, (r + quiet) * scale, scale, scale)
    p.end()
    return pix.scaled(size, size, Qt.KeepAspectRatio, Qt.FastTransformation)


def restyle_tool(w: QToolButton, name: str, solid: bool = False) -> None:
    t = THEME
    w.setIcon(icon(name, "white" if solid else t["ink"]))
    w.setStyleSheet(
        "QToolButton{border:none;border-radius:10px;background:"
        + (t["accent"] if solid else "transparent")
        + "} QToolButton:hover{background:"
        + (t["accent_hover"] if solid else t["tool_hover"])
        + "}"
    )


def tool(parent, x: int, y: int, name: str, tip: str, fn, solid: bool = False) -> QToolButton:
    w = QToolButton(parent)
    w.setIconSize(QSize(18, 18))
    w.setGeometry(x, y, 30, 30)
    w.setToolTip(tip)
    w.setAccessibleName(tip)
    w.setCursor(Qt.PointingHandCursor)
    restyle_tool(w, name, solid)
    w.clicked.connect(fn)
    return w


def txt(s: str, size: int = 14, c: str | None = None, b: bool = False) -> QLabel:
    col = THEME["ink"] if c is None else c
    a = QLabel(s)
    a.setTextFormat(Qt.PlainText)
    a.setFont(font(size, b))
    a.setStyleSheet(f"color:{col};background:transparent;")
    return a


def action(text: str, fn=None) -> QPushButton:
    b = QPushButton(text)
    b.setFont(font(13))
    b.setAutoDefault(False)
    b.setCursor(Qt.PointingHandCursor)
    if fn:
        b.clicked.connect(fn)
    return b


class Choice(QComboBox):
    def showPopup(self):
        if self.objectName() not in ("小时", "分钟"):
            return super().showPopup()
        t = THEME
        host = self.window()
        layer = QWidget(host)
        layer.setGeometry(host.rect())
        layer.setObjectName("options")
        layer.setStyleSheet(f"QWidget#options{{background:{t['overlay']};border-radius:15px}}")
        view = QListWidget(layer)
        view.setStyleSheet(
            f"QListWidget{{border:1px solid {t['sheet_border']};background:{t['bg']};color:{t['ink']};border-radius:10px;padding:4px;outline:0}}"
            "QListWidget::item{height:29px;border-radius:6px}"
            f"QListWidget::item:hover{{background:{t['chip_hover']};color:{t['accent']}}}"
            f"QListWidget::item:selected{{background:{t['accent']};color:white}}"
        )
        view.setVerticalScrollMode(QAbstractItemView.ScrollPerPixel)
        view.setHorizontalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
        for i in range(self.count()):
            item = QListWidgetItem(self.itemText(i))
            item.setTextAlignment(Qt.AlignCenter)
            view.addItem(item)
        pos = self.mapTo(host, QPoint(0, 0))
        view.setGeometry(min(host.width() - 90, pos.x() - 8), max(5, pos.y() - 250), 84, 242)

        def dismiss(*_):
            layer.hide()
            layer.deleteLater()
            self.setFocus()

        def choose(item):
            if not layer.isVisible():
                return
            n = view.row(item)
            dismiss()
            self.setCurrentIndex(n)
            self.activated.emit(n)

        layer.mousePressEvent = dismiss
        view.itemClicked.connect(choose)
        view.itemActivated.connect(choose)
        esc = QShortcut(QKeySequence("Esc"), layer)
        esc.activated.connect(dismiss)
        layer.show()
        layer.raise_()
        view.setFocus()
        view.setCurrentRow(max(0, self.currentIndex()))
        view.scrollToItem(view.currentItem(), QAbstractItemView.PositionAtCenter)

    def mousePressEvent(self, e):
        if e.button() == Qt.LeftButton:
            e.accept()
        else:
            super().mousePressEvent(e)

    def mouseReleaseEvent(self, e):
        if e.button() == Qt.LeftButton and self.rect().contains(e.position().toPoint()):
            self.showPopup()
        else:
            super().mouseReleaseEvent(e)

    def paintEvent(self, e):
        super().paintEvent(e)
        p = QPainter(self)
        p.setRenderHint(QPainter.Antialiasing)
        p.setPen(stroke(THEME["choice_arrow"], 1.5))
        x = self.width() - 13
        y = self.height() // 2
        p.drawLine(x - 3, y - 1, x, y + 2)
        p.drawLine(x, y + 2, x + 3, y - 1)


class Sheet(QDialog):
    def __init__(self, parent, popup: bool = False):
        super().__init__(parent, (Qt.Popup if popup else Qt.Dialog) | Qt.FramelessWindowHint)
        self.setAttribute(Qt.WA_TranslucentBackground)
        self.apply_sheet_style()

    def apply_sheet_style(self) -> None:
        t = THEME
        self.setStyleSheet(
            f"QDialog{{background:transparent}}"
            f"QLabel{{background:transparent;color:{t['ink']}}}"
            f"QPushButton{{padding:5px 10px;border:none;border-radius:8px;background:{t['chip_bg']};color:{t['chip_fg']}}}"
            f"QPushButton:hover,QPushButton:focus{{background:{t['chip_hover']}}}"
            f"QPushButton:checked,QPushButton#primary{{background:{t['accent']};color:white}}"
            f"QPushButton#primary:hover{{background:{t['accent_hover']}}}"
            f"QPushButton#danger{{background:{t['danger']};color:white;padding:7px 19px}}"
            f"QPushButton#danger:hover{{background:{t['danger_hover']}}}"
            f"QLineEdit,QPlainTextEdit{{border:1px solid {t['input_border']};background:{t['surface']};color:{t['ink']};border-radius:10px;padding:6px;selection-background-color:{t['accent']};selection-color:white}}"
            f"QComboBox{{combobox-popup:0;color:{t['chip_fg']};background:{t['chip_bg']};border:0;border-radius:7px;padding:4px 6px}}"
            "QComboBox::drop-down{border:none;width:0}"
            "QScrollBar:vertical{background:transparent;width:5px}"
            f"QScrollBar::handle:vertical{{background:{t['scroll_handle']};border-radius:2px;min-height:22px}}"
            "QScrollBar::add-line:vertical,QScrollBar::sub-line:vertical{height:0}"
            f"QComboBox QAbstractItemView{{color:{t['ink']};background:{t['surface']};selection-background-color:{t['accent']};selection-color:white;outline:none}}"
        )

    def paintEvent(self, e):
        t = THEME
        p = QPainter(self)
        p.setRenderHint(QPainter.Antialiasing)
        p.setPen(stroke(t["sheet_border"], 1))
        p.setBrush(QColor(t["bg"]))
        p.drawRoundedRect(QRectF(0.5, 0.5, self.width() - 1, self.height() - 1), 16, 16)

    def mousePressEvent(self, e):
        if not self.rect().contains(e.position().toPoint()):
            self.reject()
        elif e.position().y() < 45 and self.windowType() != Qt.Popup:
            self.windowHandle().startSystemMove()


class Picker(QWidget):
    changed = Signal(object)

    def __init__(self, value, clear: bool = True, repeat: bool = False):
        super().__init__()
        t = THEME
        self.setFixedWidth(304)
        self.cells: list[QPushButton] = []
        self.last = (9, 0)
        box = QVBoxLayout(self)
        box.setContentsMargins(0, 0, 0, 0)
        box.setSpacing(8)

        head = QHBoxLayout()
        self.month = txt("", 17, t["ink"], True)
        head.addWidget(self.month)
        head.addStretch()
        for k in [-1, 1]:
            b = action("‹" if k < 0 else "›", lambda _, k=k: self.page(k))
            b.setFont(font(21))
            b.setFixedSize(30, 30)
            b.setStyleSheet("padding:0")
            head.addWidget(b)
        box.addLayout(head)

        grid = QGridLayout()
        grid.setHorizontalSpacing(0)
        grid.setVerticalSpacing(2)
        for i, ch in enumerate("一二三四五六日"):
            a = txt(ch, 12, t["muted"] if i < 5 else t["accent"])
            a.setAlignment(Qt.AlignCenter)
            a.setFixedHeight(23)
            grid.addWidget(a, 0, i)
        for i in range(42):
            b = action("", lambda _, i=i: self.choose(self.start.addDays(i)))
            b.setFixedSize(34, 30)
            self.cells.append(b)
            grid.addWidget(b, 1 + i // 7, i % 7, Qt.AlignCenter)
        box.addLayout(grid)

        quick = QHBoxLayout()
        for label, n in [("今天", 0), ("明天", 1), ("一周后", 7)]:
            quick.addWidget(action(label, lambda _, n=n: self.choose(QDate.currentDate().addDays(n))))
        if clear and not repeat:
            quick.addWidget(action("清除日期", lambda: self.changed.emit(None)))
        box.addLayout(quick)

        rule = QFrame()
        rule.setFixedHeight(1)
        rule.setStyleSheet(f"background:{t['rule']}")
        box.addWidget(rule)

        row = QHBoxLayout()
        row.setSpacing(5)
        self.silent = action("仅日期")
        self.silent.setCheckable(True)
        self.silent.setEnabled(not repeat)
        self.silent.clicked.connect(self.switch)
        row.addWidget(self.silent)
        row.addStretch()
        self.h, self.m = Choice(), Choice()
        for obj, n, label in [(self.h, 24, "小时"), (self.m, 60, "分钟")]:
            obj.setObjectName(label)
            obj.setFixedSize(65, 32)
            obj.addItems([f"{i:02d}" for i in range(n)])
            obj.setMaxVisibleItems(8)
            obj.setPlaceholderText("时" if obj is self.h else "分")
            obj.setView(QListView())
            obj.view().setMaximumHeight(216)
            obj.activated.connect(self.set_time)
            row.addWidget(obj)
            if obj is self.h:
                row.addWidget(txt("∶", 15, t["ink"], True))
        box.addLayout(row)

        presets = QHBoxLayout()
        presets.setSpacing(5)
        for h in [9, 12, 15, 19, 21]:
            b = action(f"{h:02d}:00", lambda _, h=h: self.preset(h))
            b.setStyleSheet("QPushButton{padding:5px 2px}")
            presets.addWidget(b)
        box.addLayout(presets)
        self.load(value)

    def load(self, value):
        timed = isinstance(value, datetime)
        self.selected = QDate(value.date() if timed else value or date.today())
        self.page_date = QDate(self.selected.year(), self.selected.month(), 1)
        self.silent.setChecked(not timed)
        self.h.setCurrentIndex(value.hour if timed else 9)
        self.m.setCurrentIndex(value.minute if timed else 0)
        self.paint_days()
        self.mode()

    def mode(self):
        t = THEME
        silent = self.silent.isChecked()
        self.silent.setText("仅日期  ✓" if silent else "仅日期")
        if silent:
            if self.h.currentIndex() >= 0:
                self.last = (self.h.currentIndex(), self.m.currentIndex())
            self.h.setCurrentIndex(-1)
            self.m.setCurrentIndex(-1)
        else:
            if self.h.currentIndex() < 0:
                self.h.setCurrentIndex(self.last[0])
            if self.m.currentIndex() < 0:
                self.m.setCurrentIndex(self.last[1])
        for f in (self.h, self.m):
            f.setStyleSheet(
                f"QComboBox{{color:{t['disabled_fg']};background:{t['disabled_bg']}}}"
                if silent
                else f"QComboBox{{color:{t['time_active_fg']};background:{t['time_active_bg']};font-weight:bold}}"
            )

    def page(self, n: int):
        nm = self.page_date.addMonths(n)
        if 1 <= nm.year() <= 9999:
            self.page_date = nm
            self.paint_days()

    def paint_days(self):
        t = THEME
        p = self.page_date
        self.start = p.addDays(1 - p.dayOfWeek())
        self.month.setText(f"{p.year()}年 {p.month()}月")
        for i, b in enumerate(self.cells):
            d = self.start.addDays(i)
            b.setVisible(i < 35 or self.start.addDays(35).month() == p.month())
            b.setText(str(d.day()))
            active = d == self.selected
            today = d == QDate.currentDate()
            color = "white" if active else t["out_month"] if d.month() != p.month() else t["accent"] if today else t["ink"]
            fill = t["accent"] if active else t["today_fill"] if today else "transparent"
            b.setFont(font(13, active or today))
            b.setStyleSheet(
                f"QPushButton{{padding:0;border:none;border-radius:12px;color:{color};background:{fill}}}"
                f"QPushButton:hover,QPushButton:focus{{background:{t['day_hover_bg']};color:{t['day_hover_fg']}}}"
            )

    def choose(self, d: QDate):
        self.selected = d
        self.page_date = QDate(d.year(), d.month(), 1)
        self.paint_days()
        self.switch()

    def value(self):
        d = self.selected.toPython()
        return d if self.silent.isChecked() else datetime.combine(d, time(self.h.currentIndex(), self.m.currentIndex()))

    def switch(self):
        self.mode()
        self.changed.emit(self.value())

    def set_time(self, *_):
        self.silent.setChecked(False)
        self.switch()

    def preset(self, h: int):
        self.h.setCurrentIndex(h)
        self.m.setCurrentIndex(0)
        self.set_time()


def confirm_remove(parent, title: str, repeating: bool) -> bool:
    t = THEME
    dlg = Sheet(parent)
    dlg.setWindowTitle("删除事项")
    dlg.setFixedWidth(332)
    col = QVBoxLayout(dlg)
    col.setContentsMargins(24, 20, 24, 18)
    col.setSpacing(12)
    col.addWidget(txt("删除重复事项？" if repeating else "删除这条事项？", 17, t["ink"], True))
    a = txt("", 14, t["accent"], True)
    a.setText(a.fontMetrics().elidedText(title.replace("\n", " "), Qt.ElideRight, 280))
    col.addWidget(a)
    col.addSpacing(4)
    row = QHBoxLayout()
    row.addStretch()
    cancel = action("取消", dlg.reject)
    cancel.setDefault(True)
    cancel.setFixedSize(76, 35)
    yes = action("删除", dlg.accept)
    yes.setObjectName("danger")
    yes.setFixedSize(76, 35)
    row.addWidget(cancel)
    row.addWidget(yes)
    col.addLayout(row)
    cancel.setFocus()
    accepted = dlg.exec() == QDialog.Accepted
    dlg.deleteLater()
    return accepted


class Paper(QDialog):
    def __init__(self, parent):
        super().__init__(parent, Qt.Dialog | Qt.FramelessWindowHint)
        self.setAttribute(Qt.WA_TranslucentBackground)
        self.xbtn = tool(self, 0, 9, "close", "关闭", self.reject)
        self.grip = QSizeGrip(self)
        self.grip.setStyleSheet("background:transparent;width:14px;height:14px")
        self.apply_paper_style()

    def apply_paper_style(self) -> None:
        t = THEME
        self.setStyleSheet(
            "QDialog{background:transparent}"
            f"QPlainTextEdit{{border:none;background:transparent;padding:0;color:{t['ink']};selection-background-color:{t['accent']};selection-color:white}}"
            "QScrollBar:vertical{background:transparent;width:5px}"
            f"QScrollBar::handle:vertical{{background:{t['scroll_handle']};border-radius:2px;min-height:24px}}"
            "QScrollBar::add-line:vertical,QScrollBar::sub-line:vertical{height:0}"
            f"QPushButton{{background:transparent;color:{t['muted']};border:0;border-radius:9px;padding:7px 16px}}"
            f"QPushButton:hover,QPushButton:focus{{background:{t['chip_bg']}}}"
            f"QPushButton#primary{{background:{t['accent']};color:white;padding:7px 23px}}"
            f"QPushButton#copy{{padding:6px 4px;color:{t['copy_fg']}}}"
        )
        restyle_tool(self.xbtn, "close")

    def resizeEvent(self, e):
        self.xbtn.move(self.width() - 42, 9)
        self.grip.setGeometry(self.width() - 22, self.height() - 22, 15, 15)

    def mousePressEvent(self, e):
        if e.button() == Qt.LeftButton and e.position().y() < 92:
            self.windowHandle().startSystemMove()

    def paintEvent(self, e):
        t = THEME
        paper_bg = t["bg"]
        wash = t["paper_wash"]
        wash_clear = "#00" + wash[1:]
        bg_clear = "#00" + paper_bg[1:]
        p = QPainter(self)
        p.setRenderHint(QPainter.Antialiasing)
        w, h = self.width(), self.height()
        path = QPainterPath()
        path.addRoundedRect(QRectF(0.5, 0.5, w - 1, h - 1), 18, 18)
        p.setClipPath(path)
        p.fillPath(path, QColor(paper_bg))
        p.fillRect(0, 0, w, 101, grad(0, 101, [(0, t["paper_top"]), (1, paper_bg)]))
        p.save()
        p.translate(w - 256, 0)
        p.scale(0.69, 0.69)
        scene(p)
        p.restore()
        p.save()
        p.translate(w - 257, 0)
        p.fillRect(0, 0, 126, 110, grad(126, 0, [(0, wash), (1, wash_clear)]))
        p.restore()
        p.fillRect(0, 0, w, 109, grad(w, 0, [(0, wash), (0.54, wash), (0.77, wash_clear)]))
        p.fillRect(0, 79, w, 31, grad(0, 110, [(0.72, bg_clear), (1, paper_bg)]))
        p.setPen(stroke(t["paper_div"], 1))
        p.drawLine(24, h - 67, w - 24, h - 67)
        p.setBrush(Qt.NoBrush)
        p.setPen(stroke(t["paper_border"], 1))
        p.drawPath(path)


class Switch(QAbstractButton):
    def __init__(self):
        super().__init__()
        self.setCheckable(True)
        self.setCursor(Qt.PointingHandCursor)
        self.setFixedSize(44, 26)

    def paintEvent(self, e):
        t = THEME
        p = QPainter(self)
        p.setRenderHint(QPainter.Antialiasing)
        p.setPen(stroke(t["accent"], 1) if self.hasFocus() else Qt.NoPen)
        p.setBrush(QColor(t["accent"] if self.isChecked() else t["switch_off"]))
        p.drawRoundedRect(2, 2, 40, 22, 11, 11)
        p.setPen(Qt.NoPen)
        p.setBrush(Qt.white)
        p.drawEllipse(pt(31 if self.isChecked() else 13, 13), 8, 8)


def style_combo(box: QComboBox) -> QComboBox:
    """Apply crisp Bay rounded styling to any QComboBox and its popup list."""
    t = THEME
    box.setCursor(Qt.PointingHandCursor)
    box.setFont(font(14))
    lv = box.view()
    if not isinstance(lv, QListView):
        lv = QListView()
        lv.setFont(font(14))
        box.setView(lv)
    lv.setStyleSheet(
        f"QListView{{background:{t['surface']};color:{t['ink']};border:1px solid {t['sheet_border']};border-radius:8px;padding:4px;outline:none}}"
        "QListView::item{height:30px;padding:0 10px;border-radius:6px}"
        f"QListView::item:hover{{background:{t['chip_hover']};color:{t['accent']}}}"
        f"QListView::item:selected{{background:{t['accent']};color:white}}"
    )
    box.setStyleSheet(
        f"QComboBox{{padding:6px 26px 6px 12px;border:1px solid {t['input_border']};border-radius:8px;background:{t['surface']};color:{t['ink']}}}"
        f"QComboBox:hover{{border-color:{t['accent']};background:{t['hover_bg']}}}"
        f"QComboBox:focus{{border-color:{t['accent']}}}"
        "QComboBox::drop-down{subcontrol-origin:padding;subcontrol-position:top right;width:24px;border:none}"
        f"QComboBox::down-arrow{{width:0;height:0;border-left:4px solid transparent;border-right:4px solid transparent;border-top:5px solid {t['choice_arrow']}}}"
    )
    return box


class PrefsDialog(Sheet):
    def __init__(self, win, defaults: dict, save_cb):
        super().__init__(win)
        self.win = win
        self.defaults = defaults
        self.save_cb = save_cb
        self.setWindowTitle("日笺设置")
        self.setFixedWidth(452)
        self.fields = {}
        self.opts = {}
        self.ready = False

        self.row_labels: list[QLabel] = []
        self.seps: list[QFrame] = []
        self.sliders: list[tuple[QSlider, QLabel]] = []
        self.combos: list[QComboBox] = []
        self.switches: list[Switch] = []

        main = QVBoxLayout(self)
        main.setContentsMargins(24, 20, 24, 20)
        main.setSpacing(13)

        head = QHBoxLayout()
        head.setSpacing(8)
        self.title_lbl = txt("日笺设置", 20, THEME["ink"], True)
        head.addWidget(self.title_lbl)
        head.addStretch()
        self.xbtn = tool(self, 0, 0, "close", "关闭", self.reject)
        self.xbtn.setFixedSize(28, 28)
        head.addWidget(self.xbtn)
        main.addLayout(head)

        self.tabs = QTabBar()
        self.tabs.setExpanding(True)
        self.tabs.setDrawBase(False)
        self.tabs.setCursor(Qt.PointingHandCursor)
        self.tabs.setFont(font(14))
        main.addWidget(self.tabs)

        self.stack = QStackedWidget()
        main.addWidget(self.stack)
        self.tabs.currentChanged.connect(self.stack.setCurrentIndex)

        def page(name: str):
            self.tabs.addTab(name)
            panel = QWidget()
            self.stack.addWidget(panel)
            self.col = QVBoxLayout(panel)
            self.col.setContentsMargins(2, 4, 2, 2)
            self.col.setSpacing(0)
            self.col.setAlignment(Qt.AlignTop)

        def row(key, name, control):
            self.fields[key] = control
            line = QHBoxLayout()
            line.setContentsMargins(0, 11, 0, 11)
            line.setSpacing(10)
            lbl = txt(name, 15, THEME["ink"])
            self.row_labels.append(lbl)
            line.addWidget(lbl)
            line.addStretch()
            line.addWidget(control)
            self.col.addLayout(line)
            sep = QFrame()
            sep.setFixedHeight(1)
            self.seps.append(sep)
            self.col.addWidget(sep)

        def toggle(k, n):
            sw = Switch()
            self.switches.append(sw)
            row(k, n, sw)

        def select(k, n, values, labels, preview_on_change: bool = False):
            box = style_combo(QComboBox())
            box.setFixedWidth(148)
            box.addItems(labels)
            self.opts[k] = values
            self.combos.append(box)
            if preview_on_change:
                box.currentIndexChanged.connect(self.preview)
            row(k, n, box)

        def slide(k, n, lo, hi, unit, step=1):
            s = QSlider(Qt.Horizontal)
            s.setRange(lo, hi)
            s.setSingleStep(step)
            s.setFixedWidth(130)
            s.setCursor(Qt.PointingHandCursor)
            val = txt("", 13, THEME["accent"], True)
            val.setFixedWidth(56)
            val.setAlignment(Qt.AlignRight | Qt.AlignVCenter)
            self.sliders.append((s, val))
            ctl = QWidget()
            lay = QHBoxLayout(ctl)
            lay.setContentsMargins(0, 0, 0, 0)
            lay.addWidget(s)
            lay.addWidget(val)
            row(k, n, ctl)
            self.fields[k] = s
            s.valueChanged.connect(lambda v: val.setText(str(v) + unit))
            s.valueChanged.connect(self.preview)
            val.setText(str(lo) + unit)

        page("外观")
        select("theme", "主题", ["system", "light", "dark"], ["跟随系统", "浅色海湾", "深海夜色"], preview_on_change=True)
        slide("opacity", "不透明度", 60, 100, "%")
        slide("size", "任务字号", 12, 19, " px")
        slide("width", "窗口宽度", 340, 560, " px", 10)
        slide("height", "窗口高度", 420, 900, " px", 10)

        page("桌面")
        toggle("startup", "登录 Windows 后启动")
        toggle("dock", "启动时置于桌面底层")
        toggle("remember", "记住窗口位置")
        select("interval", "兜底同步间隔", [15, 30, 60, 180, 300], ["15 秒", "30 秒", "1 分钟", "3 分钟", "5 分钟"])

        page("提醒")
        toggle("sound", "提醒声音")
        select("lead", "提前提醒", [0, 5, 10, 15, 30, 60], ["到点提醒", "提前 5 分钟", "提前 10 分钟", "提前 15 分钟", "提前 30 分钟", "提前 1 小时"])
        select("snooze", "稍后提醒", [5, 10, 15, 30, 60], ["5 分钟", "10 分钟", "15 分钟", "30 分钟", "1 小时"])

        page("清单")
        toggle("group", "单列本周事项")
        select("order", "排序方式", [0, 1, 2], ["时间从早到晚", "时间从晚到早", "按标题排序"])
        toggle("hide", "隐藏未定时间的任务")

        actions = QHBoxLayout()
        actions.setContentsMargins(0, 6, 0, 0)
        actions.setSpacing(10)
        self.reset_btn = QPushButton("恢复默认")
        self.reset_btn.setObjectName("ghost")
        self.reset_btn.setFont(font(14))
        self.cancel_btn = QPushButton("取消")
        self.cancel_btn.setFont(font(14))
        self.save_btn = QPushButton("保存设置")
        self.save_btn.setObjectName("primary")
        self.save_btn.setDefault(True)
        self.save_btn.setFont(font(14, True))
        for b in (self.reset_btn, self.cancel_btn, self.save_btn):
            b.setCursor(Qt.PointingHandCursor)
            b.setAutoDefault(b is self.save_btn)
        actions.addWidget(self.reset_btn)
        actions.addStretch()
        actions.addWidget(self.cancel_btn)
        actions.addWidget(self.save_btn)
        main.addLayout(actions)

        self.reset_btn.clicked.connect(lambda: self.load(self.defaults))
        self.cancel_btn.clicked.connect(self.reject)
        self.save_btn.clicked.connect(self._on_save)
        self.apply_theme()
        self.load(win.pref)
        self.ready = True
        self.stack.setCurrentIndex(0)

    def apply_theme(self) -> None:
        t = THEME
        self.apply_sheet_style()
        self.title_lbl.setStyleSheet(f"color:{t['ink']};background:transparent;")
        restyle_tool(self.xbtn, "close")
        self.tabs.setStyleSheet(
            f"QTabBar::tab{{padding:8px 14px;margin-right:4px;color:{t['tab_fg']};background:{t['tab_bg']};border-radius:8px}}"
            f"QTabBar::tab:hover{{background:{t['tab_hover']};color:{t['accent']}}}"
            f"QTabBar::tab:selected{{background:{t['accent']};color:white;font-weight:bold}}"
        )
        for lbl in self.row_labels:
            lbl.setStyleSheet(f"color:{t['ink']};background:transparent;")
        for sep in self.seps:
            sep.setStyleSheet(f"background:{t['sep']}")
        for s, val in self.sliders:
            s.setStyleSheet(
                f"QSlider::groove:horizontal{{height:5px;background:{t['slider_groove']};border-radius:2px}}"
                f"QSlider::sub-page:horizontal{{background:{t['slider_sub']};border-radius:2px}}"
                f"QSlider::handle:horizontal{{width:15px;height:15px;margin:-5px 0;border-radius:7px;background:{t['accent']}}}"
            )
            val.setStyleSheet(f"color:{t['accent']};background:transparent;")
        for box in self.combos:
            style_combo(box)
        for sw in self.switches:
            sw.update()
        self.reset_btn.setStyleSheet(
            f"QPushButton{{border:0;border-radius:8px;padding:8px 12px;background:transparent;color:{t['muted']}}}"
            f"QPushButton:hover{{background:{t['chip_bg']};color:{t['accent']}}}"
        )
        self.cancel_btn.setStyleSheet(
            f"QPushButton{{padding:8px 18px;border:1px solid {t['input_border']};border-radius:8px;background:{t['surface']};color:{t['ink']}}}"
            f"QPushButton:hover{{background:{t['hover_bg']};border-color:{t['sheet_border']}}}"
        )
        self.save_btn.setStyleSheet(
            f"QPushButton{{padding:8px 20px;border:0;border-radius:8px;background:{t['accent']};color:white}}"
            f"QPushButton:hover{{background:{t['accent_hover']}}}"
        )
        self.update()

    def mousePressEvent(self, e):
        if e.button() == Qt.LeftButton and e.position().y() < 64:
            self.windowHandle().startSystemMove()
            return
        super().mousePressEvent(e)

    def values(self) -> dict:
        return {
            k: (self.opts[k][c.currentIndex()] if k in self.opts else c.isChecked() if isinstance(c, Switch) else c.value())
            for k, c in self.fields.items()
        }

    def load(self, d: dict):
        self.ready = False
        for k, c in self.fields.items():
            if k in self.opts:
                val = d.get(k, self.defaults[k])
                idx = self.opts[k].index(val) if val in self.opts[k] else 0
                c.setCurrentIndex(idx)
            elif isinstance(c, Switch):
                c.setChecked(d.get(k, self.defaults[k]))
            else:
                c.setValue(d.get(k, self.defaults[k]))
        self.ready = True
        self.preview()

    def preview(self, *_):
        if self.ready:
            self.win.layout_for(self.values())
            self.apply_theme()

    def _on_save(self):
        if self.save_cb(self.values()):
            self.accept()
