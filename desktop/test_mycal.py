import json
import os
import unittest
from datetime import date, datetime
from pathlib import Path
from tempfile import TemporaryDirectory
from uuid import uuid4
os.environ.setdefault('QT_QPA_PLATFORM', 'offscreen')
from PySide6.QtCore import Qt
from PySide6.QtTest import QTest
from events import Calendar, due, on_day
from mycal import application, Window, Editor

EVENT = dict(title='Review', start=900000, end=1800000, notes='', reminder=5, color=3, deleted=False)


class CalendarTests(unittest.TestCase):
    def setUp(self):
        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.a = Calendar(self.root / 'a')
        self.b = Calendar(self.root / 'b')
        self.shared = self.root / 'shared'
        self.shared.mkdir()

    def test_merge_and_delete(self):
        one = self.a.save(EVENT)
        self.b.save(dict(EVENT, title='Lunch'))
        self.a.sync(self.shared)
        self.b.sync(self.shared)
        self.a.sync(self.shared)
        self.assertEqual(self.a.events(), self.b.events())
        self.assertEqual(len(self.a.events()), 2)
        edited = self.b.save(dict(one, title='Planning'))
        self.b.sync(self.shared)
        self.a.sync(self.shared)
        self.assertIn(edited, self.a.events())
        self.a.save(dict(edited, deleted=True))
        self.a.sync(self.shared)
        self.b.sync(self.shared)
        self.assertEqual([e['title'] for e in Calendar(self.b.directory).events()], ['Lunch'])
        self.assertEqual(len(list(self.shared.glob('*.mycal'))), 4)

    def test_tie_and_invalid(self):
        key = str(uuid4())
        for i in [2, 1]:
            filename = f'{key}_123_00000000-0000-0000-0000-00000000000{i}.mycal'
            (self.shared / filename).write_text(json.dumps(dict(EVENT, id=key, updated=123, title=str(i))))
        (self.shared / 'wrong.mycal').write_text(json.dumps(dict(EVENT, id=key, updated=245)))
        (self.shared / 'partial.mycal').write_text('{')
        self.a.sync(self.shared)
        self.assertEqual(self.a.events()[0]['title'], '2')
        self.assertEqual(len(self.a.seen), 2)

    def test_reminder(self):
        self.assertFalse(due(EVENT, 599999))
        self.assertTrue(due(EVENT, 600000))
        self.assertFalse(due(EVENT, 1800000))
        self.assertFalse(due(dict(EVENT, reminder=-1), 900000))

    def test_midnight(self):
        midnight = int(datetime(2027, 2, 1).timestamp() * 1000)
        event = dict(EVENT, start=midnight-3600000, end=midnight)
        self.assertEqual(on_day([event], date(2027, 1, 31)), [event])
        self.assertFalse(on_day([event], date(2027, 2, 1)))

    def test_calendar_and_editor(self):
        app = application()
        w = Window(self.a.directory)
        w.show()
        w.select(date(2028, 1, 31))
        w.move_month(1)
        self.assertEqual(w.day, date(2028, 2, 29))
        app.processEvents()
        QTest.mouseClick(w.cells[10], Qt.LeftButton)
        self.assertEqual(w.day, date(2028, 2, 10))
        editor = Editor(w, {})
        editor.title.setText('Studio')
        editor.accept()
        event = w.store.save(editor.data)
        self.assertEqual(Editor(w, event).title.text(), 'Studio')
        w.close()


if __name__ == '__main__':
    unittest.main()
