import calendar
import sys
from datetime import date, datetime, timedelta
from pathlib import Path
from PySide6.QtCore import Qt, QDateTime, QSettings, QStandardPaths, QTimer
from PySide6.QtGui import QColor, QIcon, QPixmap, QShortcut, QPainter
from PySide6.QtWidgets import (
    QApplication, QComboBox, QDateTimeEdit, QDialog, QFileDialog, QFormLayout,
    QFrame, QGridLayout, QHBoxLayout, QLabel, QLineEdit, QMessageBox, QPlainTextEdit,
    QPushButton, QScrollArea, QSizePolicy, QSystemTrayIcon, QVBoxLayout, QWidget,
)
from events import Calendar, due, millis, on_day

COLORS = [('Blue', '#2859be', '#e0ecff'), ('Lavender', '#6941b7', '#eee6ff'),
          ('Mint', '#06735e', '#d7f5ec'), ('Rose', '#af3b61', '#ffe3ed'),
          ('Amber', '#905311', '#ffedcd')]
STYLE = """
QWidget {color:#1d2543; background:transparent; font-size:14px}
QWidget#root,QDialog,QMessageBox {background:#f5f6fd}
QFrame#sheet {background:white; border-radius:20px}
QLabel#title {font-size:25px;font-weight:650}
QLabel#muted {color:#69728b;font-size:13px}
QLabel#brand {font-size:21px;font-weight:700}
QPushButton {background:#fff; border-radius:16px;padding:10px 16px;font-weight:600}
QPushButton:hover {background:#e4e8ff}
QPushButton#primary {background:#4058cb;color:white}
QPushButton#primary:hover {background:#3046bb}
QPushButton#danger {color:#b02653}
QLineEdit,QPlainTextEdit,QDateTimeEdit,QComboBox {background:white;border-radius:8px;padding:9px;border:1px solid #dfe3f1}
QComboBox QAbstractItemView,QCalendarWidget QWidget {background:white}
QScrollArea {border:none}
QToolTip {background:#212744;color:white}
"""


def label(text, kind=''):
    w = QLabel(text)
    w.setTextFormat(Qt.PlainText)
    w.setObjectName(kind)
    return w


def button(text, action, kind=''):
    b = QPushButton(text)
    b.setObjectName(kind)
    b.clicked.connect(lambda: action())
    b.setCursor(Qt.PointingHandCursor)
    return b


def icon():
    pix = QPixmap(96, 96)
    pix.fill(Qt.transparent)
    p = QPainter(pix)
    p.setRenderHint(QPainter.Antialiasing)
    p.setPen(Qt.NoPen)
    p.setBrush(QColor('#4058cb'))
    p.drawRoundedRect(0, 0, 96, 96, 26, 26)
    p.setBrush(QColor('white'))
    p.drawRoundedRect(18, 22, 60, 57, 9, 9)
    for x in (31, 60):
        p.drawRoundedRect(x, 13, 6, 18, 3, 3)
    for x in range(3):
        for y in range(2):
            p.setBrush(QColor('#4058cb' if x == 1 and not y else '#bbc6f8'))
            p.drawEllipse(27 + x * 16, 40 + y * 16, 10, 10)
    p.end()
    return QIcon(pix)


def clock(ms):
    return datetime.fromtimestamp(ms / 1000).strftime('%H:%M')


class Day(QPushButton):
    def __init__(self, app):
        super().__init__()
        self.app = app
        self.setSizePolicy(QSizePolicy.Ignored, QSizePolicy.Ignored)
        self.setMinimumSize(70, 66)
        self.setCursor(Qt.PointingHandCursor)
        self.clicked.connect(lambda: app.select(self.day))
        self.box = QVBoxLayout(self)
        self.box.setContentsMargins(5, 6, 5, 5)
        self.box.setSpacing(3)
        self.num = label('')
        self.num.setAlignment(Qt.AlignCenter)
        self.num.setFixedSize(26, 26)
        self.box.addWidget(self.num)
        self.lines = [label(''), label(''), label('')]
        for line in self.lines:
            line.setSizePolicy(QSizePolicy.Ignored, QSizePolicy.Fixed)
            line.setFixedHeight(20)
            self.box.addWidget(line)
        self.box.addStretch()

    def mouseDoubleClickEvent(self, event):
        self.app.edit()

    def resizeEvent(self, event):
        if hasattr(self, 'entries'):
            self.pills()

    def pills(self):
        count = max(1, min(3, (self.height() - 40) // 23))
        for i, line in enumerate(self.lines):
            line.setVisible(i < count and i < len(self.entries))
            if i >= len(self.entries):
                continue
            e = self.entries[i]
            _, fg, bg = COLORS[e['color']]
            text = e['title']
            if i == count - 1 and len(self.entries) > count:
                text, fg, bg = f'+{len(self.entries) - i} more', '#4058cb', 'transparent'
            line.setStyleSheet(f'background:{bg};color:{fg};font-size:12px;font-weight:550;border-radius:6px;padding-left:6px')
            line.setText(line.fontMetrics().elidedText(text, Qt.ElideRight, self.width() - 22))

    def show_day(self, day, entries):
        self.day, self.entries = day, entries
        active = self.app.day == day
        today = day == date.today()
        fg = 'white' if today or active else '#9ca4bb' if day.month != self.app.day.month else '#263052'
        bg = '#4058cb' if today else '#7863c7' if active else 'transparent'
        self.num.setStyleSheet(f'color:{fg};background:{bg};border-radius:13px;font-weight:600')
        self.num.setText(str(day.day))
        fill, edge = ('#eef1ff', '#c5cff9') if active else ('white', '#edf0f7')
        self.setStyleSheet(f'QPushButton{{padding:0;background:{fill};border:1px solid {edge};border-radius:11px}}'
                           'QPushButton:hover,QPushButton:focus{border:1px solid #8598ed}')
        self.setAccessibleName(day.strftime('%A %d %B'))
        self.setToolTip('\n'.join(clock(e['start']) + '  ' + e['title'] for e in entries))
        self.pills()


class Editor(QDialog):
    def __init__(self, parent, event):
        super().__init__(parent)
        self.setWindowTitle('Edit event' if event else 'New event')
        self.setMinimumWidth(420)
        layout = QVBoxLayout(self)
        layout.setContentsMargins(24, 24, 24, 24)
        layout.setSpacing(18)
        layout.addWidget(label(self.windowTitle(), 'title'))
        form = QFormLayout()
        form.setSpacing(12)
        layout.addLayout(form)
        self.title = QLineEdit(event.get('title', ''))
        self.title.setMaxLength(160)
        self.title.setPlaceholderText('Event title')
        form.addRow('Title', self.title)
        base = datetime.combine(parent.day, datetime.min.time()).replace(hour=9)
        if parent.day == date.today():
            base = (datetime.now() + timedelta(hours=1)).replace(minute=0, second=0, microsecond=0)
        self.times = []
        for name, offset in [('Start', 0), ('End', 3600)]:
            value = event.get(name.lower(), int(base.timestamp() + offset) * 1000)
            field = QDateTimeEdit(QDateTime.fromMSecsSinceEpoch(value))
            field.setCalendarPopup(True)
            field.setDisplayFormat('ddd, d MMM yyyy    HH:mm')
            self.times.append(field)
            form.addRow(name, field)
        self.duration = self.times[0].dateTime().secsTo(self.times[1].dateTime())
        self.times[0].dateTimeChanged.connect(lambda dt: self.times[1].setDateTime(dt.addSecs(self.duration)))
        self.reminder = QComboBox()
        minutes = event.get('reminder', 10)
        for value in sorted({-1, 0, 5, 10, 15, 30, 60, 1440, minutes}):
            text = {-1: 'None', 0: 'At start', 60: '1 hour before', 1440: '1 day before'}
            self.reminder.addItem(text.get(value, f'{value} minutes before'), value)
        self.reminder.setCurrentIndex(self.reminder.findData(minutes))
        form.addRow('Remind me', self.reminder)
        self.color = QComboBox()
        for name, fg, bg in COLORS:
            pix = QPixmap(14, 14)
            pix.fill(QColor(fg))
            self.color.addItem(QIcon(pix), name)
        self.color.setCurrentIndex(event.get('color', 0))
        form.addRow('Color', self.color)
        self.notes = QPlainTextEdit()
        self.notes.setPlainText(event.get('notes', ''))
        self.notes.setFixedHeight(96)
        form.addRow('Notes', self.notes)
        actions = QHBoxLayout()
        if event:
            actions.addWidget(button('Delete', self.remove, 'danger'))
        actions.addStretch()
        actions.addWidget(button('Cancel', self.reject))
        save = button('Save', self.accept, 'primary')
        save.setDefault(True)
        actions.addWidget(save)
        layout.addLayout(actions)

    def remove(self):
        if QMessageBox.question(self, 'Delete event', 'Delete this event on all linked devices?') == QMessageBox.Yes:
            self.done(2)

    def accept(self):
        start, end = [v.dateTime().toMSecsSinceEpoch() for v in self.times]
        self.data = dict(title=self.title.text().strip(), notes=self.notes.toPlainText(), start=start, end=end,
                         reminder=self.reminder.currentData(), color=self.color.currentIndex(), deleted=False)
        if not self.data['title'] or end <= start or len(self.data['notes']) > 4096:
            QMessageBox.warning(self, 'Check event', 'Enter a title, an end after start, and up to 4096 characters of notes.')
            return
        super().accept()


class Window(QWidget):
    def __init__(self, directory):
        super().__init__()
        self.setObjectName('root')
        self.setWindowTitle('MyCal')
        self.resize(1220, 800)
        self.store = Calendar(directory)
        self.config = QSettings(str(self.store.directory / 'settings.ini'), QSettings.IniFormat)
        self.folder = self.config.value('folder', '')
        self.tray = QSystemTrayIcon(icon(), self)
        if self.tray.isSystemTrayAvailable():
            self.tray.show()
        self.today = date.today()
        self.day = self.today
        outer = QVBoxLayout(self)
        outer.setContentsMargins(26, 22, 26, 24)
        outer.setSpacing(22)
        head = QHBoxLayout()
        outer.addLayout(head)
        logo = label('')
        logo.setPixmap(icon().pixmap(36, 36))
        head.addWidget(logo)
        head.addWidget(label('MyCal', 'brand'))
        head.addSpacing(46)
        self.month = label('', 'title')
        self.month.setMinimumWidth(238)
        head.addWidget(self.month)
        head.addWidget(button('‹', lambda: self.move_month(-1)))
        head.addWidget(button('Today', lambda: self.select(date.today())))
        head.addWidget(button('›', lambda: self.move_month(1)))
        head.addStretch()
        self.status = button('', self.link)
        head.addWidget(self.status)
        head.addSpacing(8)
        head.addWidget(button('＋  New event', self.edit, 'primary'))
        row = QHBoxLayout()
        row.setSpacing(20)
        outer.addLayout(row, 1)
        sheet = QFrame()
        sheet.setObjectName('sheet')
        row.addWidget(sheet, 1)
        grid = QGridLayout(sheet)
        grid.setContentsMargins(12, 12, 12, 12)
        grid.setSpacing(3)
        for i, day in enumerate(calendar.day_abbr):
            w = label(day.upper(), 'muted')
            w.setFixedHeight(32)
            w.setAlignment(Qt.AlignCenter)
            grid.addWidget(w, 0, i)
            grid.setColumnStretch(i, 1)
        self.cells = [Day(self) for _ in range(42)]
        for i, cell in enumerate(self.cells):
            grid.addWidget(cell, i // 7 + 1, i % 7)
            grid.setRowStretch(i // 7 + 1, 1)
        side = QFrame()
        side.setObjectName('sheet')
        side.setFixedWidth(302)
        row.addWidget(side)
        layout = QVBoxLayout(side)
        layout.setContentsMargins(18, 24, 18, 18)
        self.caption = label('', 'muted')
        self.heading = label('', 'title')
        layout.addWidget(self.caption)
        layout.addWidget(self.heading)
        layout.addSpacing(16)
        self.listing = QScrollArea()
        self.listing.setWidgetResizable(True)
        layout.addWidget(self.listing)
        QShortcut('Ctrl+N', self, activated=self.edit)
        QShortcut('Ctrl+T', self, activated=lambda: self.select(date.today()))
        self.timer = QTimer(self)
        self.timer.timeout.connect(self.refresh)
        self.timer.start(10000)
        self.refresh(force=True)

    def move_month(self, offset):
        year, m = divmod(self.day.year * 12 + self.day.month - 1 + offset, 12)
        if 1 < year < 9999:
            self.select(date(year, m + 1, min(self.day.day, calendar.monthrange(year, m + 1)[1])))

    def select(self, day):
        self.day = day
        self.month.setText(day.strftime('%B %Y'))
        events = self.store.events()
        first = day.replace(day=1)
        for i, cell in enumerate(self.cells):
            d = first + timedelta(days=i - first.weekday())
            cell.show_day(d, on_day(events, d))
        entries = on_day(events, day)
        self.caption.setText('TODAY' if day == date.today() else day.strftime('%A').upper())
        self.heading.setText(day.strftime('%B ') + str(day.day))
        pane = QWidget()
        items = QVBoxLayout(pane)
        items.setContentsMargins(0, 0, 0, 0)
        items.setSpacing(12)
        items.addWidget(label(f"{len(entries)} event{'' if len(entries) == 1 else 's'}" if entries else 'No events scheduled', 'muted'))
        for e in entries:
            _, fg, bg = COLORS[e['color']]
            item = button('', lambda event=e: self.edit(event))
            item.setAccessibleName(e['title'])
            item.setStyleSheet(f'QPushButton{{background:{bg};border-radius:14px;padding:0}}'
                               f'QPushButton:hover{{border:1px solid {fg}}}')
            block = QVBoxLayout(item)
            block.setContentsMargins(15, 14, 15, 14)
            time = label(clock(e['start']) + '  –  ' + clock(e['end']))
            time.setStyleSheet(f'color:{fg};font-weight:600;font-size:13px')
            block.addWidget(time)
            title = label(e['title'])
            title.setStyleSheet('font-weight:650;font-size:16px')
            title.setWordWrap(True)
            block.addWidget(title)
            if e['notes']:
                note = label(e['notes'].splitlines()[0][:30], 'muted')
                note.setWordWrap(True)
                block.addWidget(note)
            item.setFixedHeight(block.sizeHint().height() + 6)
            items.addWidget(item)
        items.addStretch()
        self.listing.setWidget(pane)

    def edit(self, event=None):
        event = event or {}
        editor = Editor(self, event)
        result = editor.exec()
        if not result:
            return
        try:
            revision = self.store.save(dict(event, deleted=True) if result == 2 else {**event, **editor.data})
        except (OSError, ValueError) as error:
            QMessageBox.warning(self, 'Could not save', str(error))
            return
        if result != 2:
            self.day = datetime.fromtimestamp(revision['start'] / 1000).date()
        self.refresh(force=True)

    def link(self):
        if self.folder:
            if QMessageBox.question(self, 'Disconnect MySync?', f'{self.folder}\n\nKeep all local and shared files and stop syncing?') != QMessageBox.Yes:
                return
            self.folder = ''
        else:
            path = QFileDialog.getExistingDirectory(self, 'Select your MySync calendar folder')
            if not path:
                return
            if QMessageBox.question(self, 'Merge calendars?', f'Copy local events and their history to {path} and import its MyCal events?') != QMessageBox.Yes:
                return
            self.folder = path
        self.config.setValue('folder', self.folder)
        self.refresh(force=True)

    def refresh(self, force=False):
        try:
            changed = self.store.sync(Path(self.folder) if self.folder else None)
            self.status.setText('MySync linked' if self.folder else 'Link MySync')
            self.status.setToolTip(self.folder or 'Local calendar')
        except OSError as error:
            self.status.setText('MySync offline')
            self.status.setToolTip(str(error))
            changed = True
        if force or changed or self.today != date.today():
            self.today = date.today()
            self.select(self.day)
        for e in self.store.events():
            key = 'notified/' + e['id']
            revision = self.store.latest[e['id']][1]
            if due(e, millis()) and self.config.value(key) != revision:
                self.config.setValue(key, revision)
                message = clock(e['start']) + '   ' + e['title']
                if self.tray.isVisible() and self.tray.supportsMessages():
                    self.tray.showMessage('MyCal', message)
                else:
                    alert = QMessageBox(QMessageBox.Information, 'MyCal', message, parent=self)
                    alert.setTextFormat(Qt.PlainText)
                    alert.setAttribute(Qt.WA_DeleteOnClose)
                    alert.show()
                    QApplication.alert(self)


def application():
    app = QApplication(sys.argv)
    app.setApplicationName('MyCal')
    app.setStyle('Fusion')
    app.setStyleSheet(STYLE)
    app.setWindowIcon(icon())
    return app


if __name__ == '__main__':
    app = application()
    window = Window(QStandardPaths.writableLocation(QStandardPaths.AppLocalDataLocation))
    window.show()
    sys.exit(app.exec())
