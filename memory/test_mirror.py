import sqlite3
import unittest
from pathlib import Path
from memory import save,entry
from mirror import page
from gateway import PHONE_ACTIONS

class MirrorTest(unittest.TestCase):
    def setUp(self):
        self.db=sqlite3.connect(':memory:')
        self.db.row_factory=sqlite3.Row
        self.db.executescript(Path(__file__).with_name('schema.sql').read_text())
        self.addCleanup(self.db.close)
    def put(self,n,state='current'):
        save(self.db,str(n),entry('notes',None,'','标题','示例',{'fields':{}},state),'test')
    def fetch(self,prior=None):
        return page(self.db,dict(action='sync_page',after=prior['after'] if prior else 0,
                                 stamp=prior['stamp'] if prior else ''))
    def test_paging(self):
        for i in range(105): self.put(i)
        first=self.fetch()
        self.assertTrue(first['more'])
        self.put(0,'retracted')
        self.put(1,'reference')
        second=self.fetch(first)
        self.assertFalse(second['more'])
        self.assertEqual(104,second['count'])
        self.assertEqual(7,len(second['changes']))
        self.assertEqual({'id','removed','seq'},set(second['changes'][-2]))
        self.assertEqual('reference',second['changes'][-1]['state'])
        self.assertFalse(self.fetch(second)['changes'])
        self.assertTrue(self.fetch(dict(second,stamp='other'))['reset'])
    def test_limits(self):
        self.assertNotIn('sync_page',PHONE_ACTIONS)
        for extra in [dict(query='sql'),dict(after=-1),dict(after=True),dict(after=2**80)]:
            with self.assertRaises(ValueError):
                page(self.db,dict(dict(action='sync_page',after=0,stamp=''),**extra))
    def test_latest_only(self):
        self.put(1)
        self.put(1,'superseded')
        self.put(2,'reference')
        page1=self.fetch()
        self.assertEqual(1,page1['count'])
        self.assertEqual(2,len(page1['changes']))
        self.assertTrue(page1['changes'][0]['removed'])

if __name__=='__main__': unittest.main()
