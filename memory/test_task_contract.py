"""Exercise Android-generated task summaries in a disposable, in-memory journal."""
import json
from pathlib import Path
import unittest
from memory import dispatch
from mirror import page
from test_phone_notes import request

SAMPLES = Path(__file__).resolve().parents[1] / 'app/build/task-samples'


class TaskContract(unittest.TestCase):
    def test_android_summaries(self):
        # Run the Android unit tests first. Keep Python-only runs independent.
        if not SAMPLES.is_dir():
            self.skipTest('run :app:testDebugUnitTest to generate task samples')
        import sqlite3
        db = sqlite3.connect(':memory:')
        self.addCleanup(db.close)
        db.row_factory = sqlite3.Row
        db.executescript(Path(__file__).with_name('schema.sql').read_text())
        from phone_notes import change
        for kind, category in [('Workout','训练内容'), ('Shopping','随记'), ('Diary','随记')]:
            with self.subTest(kind=kind), db:
                note = (SAMPLES / (kind + '.txt')).read_text()
                req = request(ts=1797476400000, raw=note, content=note)
                receipt = change(db, req)
                self.assertEqual(receipt, change(db, req))
                self.assertEqual(category, receipt['category'])
                self.assertEqual(2, len(receipt['changed']))
                rows = dispatch(db,dict(action='voice_page'))['rows']
                self.assertEqual([req['request_id']], [row['id'] for row in rows])
                synced = page(db,dict(action='sync_page',after=0,stamp=''))
                self.assertEqual(2, synced['count'])
                linked = db.execute("SELECT kind,day,body,extra FROM records WHERE id=?",
                                    (receipt['changed'][1]['id'],)).fetchone()
                self.assertEqual('2026-12-17',linked['day'])
                if kind == 'Workout':
                    self.assertEqual('daily', linked['kind'])
                    self.assertEqual('已完成推胸2组（30公斤12次、30公斤10次）',
                                     json.loads(linked['extra'])['fields']['训练内容'])
                else:
                    self.assertEqual('notes', linked['kind'])
                    self.assertIn(note.split('：',1)[1].rstrip('。'), linked['body'])
                change(db, request('undo',**receipt['changed'][0]))
                self.assertFalse(dispatch(db,dict(action='voice_page'))['rows'])
                self.assertEqual(0,page(db,dict(action='sync_page',after=0,stamp=''))['count'])


if __name__ == '__main__':
    unittest.main()
