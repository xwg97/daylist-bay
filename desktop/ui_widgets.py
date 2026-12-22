"""Reusable Bay UI primitives, custom Picker, Paper detail canvas, Prefs dialog, and ReminderToast."""
from __future__ import annotations

import random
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
    QPushButton,
    QSizeGrip,
    QSlider,
    QStackedWidget,
    QTabBar,
    QToolButton,
    QVBoxLayout,
    QWidget,
)

ink = "#18354C"
accent = "#146C80"
muted = "#577080"
bg = "#FBFDFE"
hot = "#B54D37"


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


def scene(p: QPainter) -> None:
    p.fillRect(0, 0, 372, 157, grad(0, 157, [(0, "#C9E8F2"), (0.45, "#F0F7F5"), (0.68, "#FFEACA"), (1, bg)]))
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
    p.fillRect(0, 104, 372, 53, grad(0, 157, [(0.66, "#7CBCCA"), (0.8, "#B4DADE"), (1, bg)]))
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
    p.fillRect(0, 125, 372, 33, grad(0, 157, [(0.8, "#00FBFDFE"), (1, bg)]))


def icon(name: str, col: str = ink) -> QIcon:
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
    p.fillPath(path, QColor(accent))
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
    p.setBrush(QColor(ink))
    for r, row in enumerate(matrix):
        for c, bit in enumerate(row):
            if bit:
                p.drawRect((c + quiet) * scale, (r + quiet) * scale, scale, scale)
    p.end()
    return pix.scaled(size, size, Qt.KeepAspectRatio, Qt.FastTransformation)


def tool(parent, x: int, y: int, name: str, tip: str, fn, solid: bool = False) -> QToolButton:
    w = QToolButton(parent)
    w.setIcon(icon(name, "white" if solid else ink))
    w.setIconSize(QSize(18, 18))
    w.setGeometry(x, y, 30, 30)
    w.setToolTip(tip)
    w.setAccessibleName(tip)
    w.setCursor(Qt.PointingHandCursor)
    w.setStyleSheet(
        "QToolButton{border:none;border-radius:10px;background:"
        + ("#146C80" if solid else "transparent")
        + "} QToolButton:hover{background:"
        + ("#10556A" if solid else "#3D92B02A")
        + "}"
    )
    w.clicked.connect(fn)
    return w


def txt(s: str, size: int = 14, c: str = ink, b: bool = False) -> QLabel:
    a = QLabel(s)
    a.setTextFormat(Qt.PlainText)
    a.setFont(font(size, b))
    a.setStyleSheet(f"color:{c};background:transparent;")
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
        host = self.window()
        layer = QWidget(host)
        layer.setGeometry(host.rect())
        layer.setObjectName("options")
        layer.setStyleSheet("QWidget#options{background:rgba(20,47,57,28);border-radius:15px}")
        view = QListWidget(layer)
        view.setStyleSheet(
            "QListWidget{border:1px solid #B9D4DE;background:#FBFDFE;color:#18354C;border-radius:10px;padding:4px;outline:0}"
            "QListWidget::item{height:29px;border-radius:6px}"
            "QListWidget::item:hover{background:#E3F1F4;color:#146C80}"
            "QListWidget::item:selected{background:#146C80;color:white}"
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
        p.setPen(stroke("#346579", 1.5))
        x = self.width() - 13
        y = self.height() // 2
        p.drawLine(x - 3, y - 1, x, y + 2)
        p.drawLine(x, y + 2, x + 3, y - 1)


class Sheet(QDialog):
    def __init__(self, parent, popup: bool = False):
        super().__init__(parent, (Qt.Popup if popup else Qt.Dialog) | Qt.FramelessWindowHint)
        self.setAttribute(Qt.WA_TranslucentBackground)
        self.setStyleSheet(
            """
            QDialog{background:transparent}
            QLabel{background:transparent;color:#18354C}
            QPushButton{padding:5px 10px;border:none;border-radius:8px;background:#EAF3F5;color:#215B69}
            QPushButton:hover,QPushButton:focus{background:#D8EDF1}
            QPushButton:checked,QPushButton#primary{background:#146C80;color:white}
            QPushButton#danger{background:#BE453D;color:white;padding:7px 19px}
            QPushButton#danger:hover{background:#9D3831}
            QLineEdit,QPlainTextEdit{border:1px solid #D8E7EB;background:white;color:#18354C;border-radius:10px;padding:6px;selection-background-color:#146C80;selection-color:white}
            QComboBox{combobox-popup:0;color:#174959;background:#E9F3F6;border:0;border-radius:7px;padding:4px 6px}
            QComboBox::drop-down{border:none;width:0}
            QScrollBar:vertical{background:transparent;width:5px}
            QScrollBar::handle:vertical{background:#BCD4D9;border-radius:2px;min-height:22px}
            QScrollBar::add-line:vertical,QScrollBar::sub-line:vertical{height:0}
            QComboBox QAbstractItemView{color:#18354C;background:white;selection-background-color:#146C80;selection-color:white;outline:none}
            """
        )

    def paintEvent(self, e):
        p = QPainter(self)
        p.setRenderHint(QPainter.Antialiasing)
        p.setPen(stroke("#BCD5DC", 1))
        p.setBrush(QColor("#FBFDFE"))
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
        self.setFixedWidth(304)
        self.cells: list[QPushButton] = []
        self.last = (9, 0)
        box = QVBoxLayout(self)
        box.setContentsMargins(0, 0, 0, 0)
        box.setSpacing(8)

        head = QHBoxLayout()
        self.month = txt("", 17, ink, True)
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
            a = txt(ch, 12, muted if i < 5 else accent)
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
        rule.setStyleSheet("background:#DFEBEF")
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
                row.addWidget(txt("∶", 15, ink, True))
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
                "QComboBox{color:#567584;background:#EDF3F5}"
                if silent
                else "QComboBox{color:#105F72;background:#D9EEF1;font-weight:bold}"
            )

    def page(self, n: int):
        nm = self.page_date.addMonths(n)
        if 1 <= nm.year() <= 9999:
            self.page_date = nm
            self.paint_days()

    def paint_days(self):
        p = self.page_date
        self.start = p.addDays(1 - p.dayOfWeek())
        self.month.setText(f"{p.year()}年 {p.month()}月")
        for i, b in enumerate(self.cells):
            d = self.start.addDays(i)
            b.setVisible(i < 35 or self.start.addDays(35).month() == p.month())
            b.setText(str(d.day()))
            active = d == self.selected
            today = d == QDate.currentDate()
            color = "white" if active else "#879DA9" if d.month() != p.month() else accent if today else ink
            fill = accent if active else "#DEF0F2" if today else "transparent"
            b.setFont(font(13, active or today))
            b.setStyleSheet(
                f"QPushButton{{padding:0;border:none;border-radius:12px;color:{color};background:{fill}}}"
                "QPushButton:hover,QPushButton:focus{background:#D5EBEF;color:#135C6D}"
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
    dlg = Sheet(parent)
    dlg.setWindowTitle("删除事项")
    dlg.setFixedWidth(352)
    col = QVBoxLayout(dlg)
    col.setContentsMargins(24, 22, 24, 20)
    col.setSpacing(12)
    col.addWidget(txt("删除重复事项？" if repeating else "删除这条事项？", 18, ink, True))
    a = txt("", 14, accent, True)
    a.setText(a.fontMetrics().elidedText(title.replace("\n", " "), Qt.ElideRight, 298))
    col.addWidget(a)
    msg = txt(
        "删除后，所有同步设备都会移除这条事项、正文和后续重复安排。"
        if repeating
        else "这条事项和正文将从所有同步设备中删除。",
        14,
        "#425E71",
    )
    msg.setWordWrap(True)
    col.addWidget(msg)
    col.addSpacing(5)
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
        self.setStyleSheet(
            "QDialog{background:transparent}"
            "QPlainTextEdit{border:none;background:transparent;padding:0;color:#18354C;selection-background-color:#237886;selection-color:white}"
            "QScrollBar:vertical{background:transparent;width:5px}"
            "QScrollBar::handle:vertical{background:#BCD4D9;border-radius:2px;min-height:24px}"
            "QScrollBar::add-line:vertical,QScrollBar::sub-line:vertical{height:0}"
            "QPushButton{background:transparent;color:#526E7C;border:0;border-radius:9px;padding:7px 16px}"
            "QPushButton:hover,QPushButton:focus{background:#E6F1F4}"
            "QPushButton#primary{background:#146C80;color:white;padding:7px 23px}"
            "QPushButton#copy{padding:6px 4px;color:#497382}"
        )
        self.xbtn = tool(self, 0, 9, "close", "关闭", self.reject)
        self.grip = QSizeGrip(self)
        self.grip.setStyleSheet("background:transparent;width:14px;height:14px")

    def resizeEvent(self, e):
        self.xbtn.move(self.width() - 42, 9)
        self.grip.setGeometry(self.width() - 22, self.height() - 22, 15, 15)

    def mousePressEvent(self, e):
        if e.button() == Qt.LeftButton and e.position().y() < 92:
            self.windowHandle().startSystemMove()

    def paintEvent(self, e):
        p = QPainter(self)
        p.setRenderHint(QPainter.Antialiasing)
        w, h = self.width(), self.height()
        path = QPainterPath()
        path.addRoundedRect(QRectF(0.5, 0.5, w - 1, h - 1), 18, 18)
        p.setClipPath(path)
        p.fillPath(path, QColor(bg))
        p.fillRect(0, 0, w, 101, grad(0, 101, [(0, "#E5F4F8"), (1, bg)]))
        p.save()
        p.translate(w - 256, 0)
        p.scale(0.69, 0.69)
        scene(p)
        p.restore()
        p.save()
        p.translate(w - 257, 0)
        p.fillRect(0, 0, 126, 110, grad(126, 0, [(0, "#EFF8FB"), (1, "#00EFF8FB")]))
        p.restore()
        p.fillRect(0, 0, w, 109, grad(w, 0, [(0, "#EFF8FB"), (0.54, "#EFF8FB"), (0.77, "#00EFF8FB")]))
        p.fillRect(0, 79, w, 31, grad(0, 110, [(0.72, "#00FBFDFE"), (1, bg)]))
        p.setPen(stroke("#DDE9ED", 1))
        p.drawLine(24, h - 67, w - 24, h - 67)
        p.setBrush(Qt.NoBrush)
        p.setPen(stroke("#C2DCE3", 1))
        p.drawPath(path)


class Switch(QAbstractButton):
    def __init__(self):
        super().__init__()
        self.setCheckable(True)
        self.setCursor(Qt.PointingHandCursor)
        self.setFixedSize(44, 26)

    def paintEvent(self, e):
        p = QPainter(self)
        p.setRenderHint(QPainter.Antialiasing)
        p.setPen(stroke("#55AAC2", 1) if self.hasFocus() else Qt.NoPen)
        p.setBrush(QColor(accent if self.isChecked() else "#BCCCD1"))
        p.drawRoundedRect(2, 2, 40, 22, 11, 11)
        p.setPen(Qt.NoPen)
        p.setBrush(Qt.white)
        p.drawEllipse(pt(31 if self.isChecked() else 13, 13), 8, 8)


def style_combo(box: QComboBox) -> QComboBox:
    """Apply crisp Bay rounded styling to any QComboBox and its popup list."""
    box.setCursor(Qt.PointingHandCursor)
    box.setFont(font(14))
    lv = QListView()
    lv.setFont(font(14))
    lv.setStyleSheet(
        "QListView{background:#FBFDFE;color:#18354C;border:1px solid #C6DCE3;border-radius:8px;padding:4px;outline:none}"
        "QListView::item{height:30px;padding:0 10px;border-radius:6px}"
        "QListView::item:hover{background:#E3F1F5;color:#146C80}"
        "QListView::item:selected{background:#146C80;color:white}"
    )
    box.setView(lv)
    box.setStyleSheet(
        "QComboBox{padding:6px 26px 6px 12px;border:1px solid #CFE0E8;border-radius:8px;background:white;color:#18354C}"
        "QComboBox:hover{border-color:#7FB5C4;background:#F6FBFC}"
        "QComboBox:focus{border-color:#146C80}"
        "QComboBox::drop-down{subcontrol-origin:padding;subcontrol-position:top right;width:24px;border:none}"
        "QComboBox::down-arrow{width:0;height:0;border-left:4px solid transparent;border-right:4px solid transparent;border-top:5px solid #4D7384}"
    )
    return box


class PrefsDialog(Sheet):
    def __init__(self, win, defaults: dict, save_cb):
        super().__init__(win)
        self.win = win
        self.defaults = defaults
        self.save_cb = save_cb
        self.setWindowTitle("日笺设置")
        self.setFixedWidth(476)
        self.fields = {}
        self.opts = {}
        self.ready = False

        main = QVBoxLayout(self)
        main.setContentsMargins(24, 20, 24, 20)
        main.setSpacing(13)

        head = QHBoxLayout()
        head.setSpacing(8)
        head.addWidget(txt("日笺设置", 20, ink, True))
        head.addSpacing(4)
        head.addWidget(txt("仅此电脑", 12, muted))
        head.addStretch()
        xbtn = tool(self, 0, 0, "close", "关闭", self.reject)
        xbtn.setFixedSize(28, 28)
        head.addWidget(xbtn)
        main.addLayout(head)

        self.tabs = QTabBar()
        self.tabs.setExpanding(True)
        self.tabs.setDrawBase(False)
        self.tabs.setCursor(Qt.PointingHandCursor)
        self.tabs.setFont(font(14))
        self.tabs.setStyleSheet(
            "QTabBar::tab{padding:8px 16px;margin-right:4px;color:#4B6B7D;background:#EAF2F5;border-radius:8px}"
            "QTabBar::tab:hover{background:#DCECEF;color:#146C80}"
            "QTabBar::tab:selected{background:#146C80;color:white;font-weight:bold}"
        )
        main.addWidget(self.tabs)
        self.stack = QStackedWidget()
        main.addWidget(self.stack)
        self.tabs.currentChanged.connect(self.stack.setCurrentIndex)

        def page(name: str):
            self.tabs.addTab(name)
            panel = QWidget()
            self.stack.addWidget(panel)
            self.col = QVBoxLayout(panel)
            self.col.setContentsMargins(2, 2, 2, 2)
            self.col.setSpacing(0)
            self.col.setAlignment(Qt.AlignTop)

        def row(key, name, hint, control):
            self.fields[key] = control
            line = QHBoxLayout()
            line.setContentsMargins(0, 12, 0, 12)
            line.setSpacing(10)
            text = QVBoxLayout()
            text.setSpacing(3)
            text.addWidget(txt(name, 15, ink))
            text.addWidget(txt(hint, 13, muted))
            line.addLayout(text)
            line.addStretch()
            line.addWidget(control)
            self.col.addLayout(line)
            sep = QFrame()
            sep.setFixedHeight(1)
            sep.setStyleSheet("background:#E4EDF0")
            self.col.addWidget(sep)

        def toggle(k, n, h):
            row(k, n, h, Switch())

        def select(k, n, h, values, labels):
            box = style_combo(QComboBox())
            box.setFixedWidth(148)
            box.addItems(labels)
            self.opts[k] = values
            row(k, n, h, box)

        def slide(k, n, h, lo, hi, unit, step=1):
            s = QSlider(Qt.Horizontal)
            s.setRange(lo, hi)
            s.setSingleStep(step)
            s.setFixedWidth(130)
            s.setCursor(Qt.PointingHandCursor)
            s.setStyleSheet(
                "QSlider::groove:horizontal{height:5px;background:#D6E5EB;border-radius:2px}"
                "QSlider::sub-page:horizontal{background:#42949D;border-radius:2px}"
                "QSlider::handle:horizontal{width:15px;height:15px;margin:-5px 0;border-radius:7px;background:#146C80}"
            )
            val = txt("", 13, accent, True)
            val.setFixedWidth(56)
            val.setAlignment(Qt.AlignRight | Qt.AlignVCenter)
            ctl = QWidget()
            l = QHBoxLayout(ctl)
            l.setContentsMargins(0, 0, 0, 0)
            l.addWidget(s)
            l.addWidget(val)
            row(k, n, h, ctl)
            self.fields[k] = s
            s.valueChanged.connect(lambda v: val.setText(str(v) + unit))
            s.valueChanged.connect(self.preview)
            val.setText(str(lo) + unit)

        page("外观")
        slide("opacity", "不透明度", "降低后可透出桌面壁纸", 60, 100, "%")
        slide("size", "任务字号", "调整标题和时间的大小", 12, 19, " px")
        slide("width", "窗口宽度", "加宽可显示更长的标题", 340, 560, " px", 10)
        slide("height", "窗口高度", "调整可见的任务行数", 420, 900, " px", 10)

        page("桌面")
        toggle("startup", "登录 Windows 后启动", "仅对当前 Windows 用户生效")
        toggle("dock", "启动时置于桌面底层", "关闭后启动时直接显示浮窗")
        toggle("remember", "记住窗口位置", "下次打开时恢复上次停留的位置")
        select("interval", "兜底同步间隔", "实时同步下仅作离线兜底检查", [15, 30, 60, 180, 300], ["15 秒", "30 秒", "1 分钟", "3 分钟", "5 分钟"])
        self.col.addSpacing(12)
        self.col.addWidget(txt("全局快捷键：Alt+Shift+D 随时呼出日笺，Ctrl+Shift+V 智能提取剪贴板。", 12, muted))

        page("提醒")
        toggle("sound", "提醒声音", "关闭声音后仍弹出右下角提醒卡片")
        select("lead", "提前提醒", "用于未单独设置提前量的定时任务", [0, 5, 10, 15, 30, 60], ["到点提醒", "提前 5 分钟", "提前 10 分钟", "提前 15 分钟", "提前 30 分钟", "提前 1 小时"])
        select("snooze", "稍后提醒", "点击右下角卡片稍后提醒的时长", [5, 10, 15, 30, 60], ["5 分钟", "10 分钟", "15 分钟", "30 分钟", "1 小时"])
        self.col.addSpacing(12)
        self.col.addWidget(txt("仅在日笺运行时弹出右下角提醒卡片；另一端完成后自动消重。", 12, muted))

        page("清单")
        toggle("group", "单列本周事项", "本周从周一到周日，其他待办归入未完成")
        select("order", "排序方式", "置顶项始终排在组内最前", [0, 1, 2], ["时间从早到晚", "时间从晚到早", "按标题排序"])
        toggle("hide", "隐藏未定时间的任务", "只影响显示，不会删除或停止同步")
        self.col.addSpacing(12)
        self.col.addWidget(txt("隐藏后，快速添加的无日期任务也会被收起。", 12, muted))

        actions = QHBoxLayout()
        actions.setContentsMargins(0, 6, 0, 0)
        actions.setSpacing(10)
        reset = QPushButton("恢复默认")
        reset.setObjectName("ghost")
        reset.setFont(font(14))
        reset.setStyleSheet(
            "QPushButton{border:0;border-radius:8px;padding:8px 12px;background:transparent;color:#577080}"
            "QPushButton:hover{background:#EBF3F5;color:#146C80}"
        )
        cancel = QPushButton("取消")
        cancel.setFont(font(14))
        cancel.setStyleSheet(
            "QPushButton{padding:8px 18px;border:1px solid #CFE0E8;border-radius:8px;background:white;color:#18354C}"
            "QPushButton:hover{background:#EAF4F7;border-color:#9AC2D0}"
        )
        save = QPushButton("保存设置")
        save.setObjectName("primary")
        save.setDefault(True)
        save.setFont(font(14, True))
        save.setStyleSheet(
            "QPushButton{padding:8px 20px;border:0;border-radius:8px;background:#146C80;color:white}"
            "QPushButton:hover{background:#0E5566}"
        )
        for b in (reset, cancel, save):
            b.setCursor(Qt.PointingHandCursor)
            b.setAutoDefault(b is save)
        actions.addWidget(reset)
        actions.addStretch()
        actions.addWidget(cancel)
        actions.addWidget(save)
        main.addLayout(actions)

        reset.clicked.connect(lambda: self.load(self.defaults))
        cancel.clicked.connect(self.reject)
        save.clicked.connect(self._on_save)
        self.load(win.pref)
        self.ready = True
        self.stack.setCurrentIndex(0)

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
                c.setCurrentIndex(self.opts[k].index(d[k]))
            elif isinstance(c, Switch):
                c.setChecked(d[k])
            else:
                c.setValue(d[k])
        self.ready = True
        self.preview()

    def preview(self, *_):
        if self.ready:
            self.win.layout_for(self.values())

    def _on_save(self):
        if self.save_cb(self.values()):
            self.accept()
