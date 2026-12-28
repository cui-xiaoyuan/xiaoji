"""Isolated transaction checks. All data here is synthetic."""
import json
from pathlib import Path
import sqlite3
import unittest
import uuid
from memory import dispatch,save,entry
from phone_notes import change,history,WEIGHT,WAIST

def request(mode='add',**kw):
    return dict(action='note_change',mode=mode,request_id=str(uuid.uuid4()),**kw)


class TestChanges(unittest.TestCase):
    def setUp(self):
        self.db=sqlite3.connect(':memory:')
        self.db.row_factory=sqlite3.Row
        self.db.executescript(Path(__file__).with_name('schema.sql').read_text())
        self.addCleanup(self.db.close)
    def submit(self,req):
        with self.db:
            return change(self.db,req)
    def add(self,text):
        return self.submit(request(ts=1797379200000,raw=text,content='测试'))
    def act(self,prev,mode,text=None):
        return self.submit(request(mode,**prev['changed'][0],**({} if text is None else {'text':text})))
    def fields(self,kind='daily'):
        return json.loads(self.db.execute("select extra from records where kind=? and state='current'",(kind,)).fetchone()[0])['fields']
    def test_numeric_undo(self):
        initial=self.add('记一下，今天早上体重74.3公斤')
        self.assertEqual('74.3',self.fields()[WEIGHT])
        edited=self.act(initial,'replace','73.4')
        self.assertEqual('73.4',self.fields()[WEIGHT])
        self.assertEqual('73.4',self.db.execute('select value_text from measurements').fetchone()[0])
        self.act(edited,'undo')
        self.assertEqual('74.3',self.fields()[WEIGHT])
        rows=history(self.db,dict(action='note_history',id=initial['changed'][0]['id']))['rows']
        self.assertEqual(3,len(rows))
        self.assertEqual(rows[0]['content'],rows[-1]['content'])
    def test_second_measurement_preserves_first(self):
        first=self.add('体重150斤')
        second=self.add('体重73.5公斤')
        self.assertIn('73.5',self.fields()['备注'])
        self.assertEqual('75',self.fields()[WEIGHT])
        self.act(second,'undo')
        self.assertEqual('',self.fields()['备注'])
        self.assertEqual('75',self.fields()[WEIGHT])
        with self.assertRaisesRegex(ValueError,'version_conflict'): self.act(first,'undo')
    def test_conflict_atomic(self):
        item=self.add('体重65公斤')
        self.add('早餐吃了面包')
        with self.assertRaisesRegex(ValueError,'version_conflict'): self.act(item,'replace','63')
        self.assertEqual('65',self.fields()[WEIGHT])
        self.assertEqual('面包',self.fields()['早餐'])
        self.assertEqual(2,self.db.execute("select count(*) from records where kind='voice'").fetchone()[0])
    def test_replay_and_scope(self):
        req=request(ts=1797379200000,raw='工作：做好笔记',content='测试')
        initial=self.submit(req)
        self.assertEqual(initial,self.submit(req))
        with self.assertRaisesRegex(ValueError,'request_reuse'): self.submit(dict(req,content='另一个'))
        with self.assertRaises(ValueError): self.submit(request('undo',**initial['changed'][1]))
        with self.assertRaises(ValueError): history(self.db,dict(action='note_history',id=initial['changed'][1]['id']))
        self.assertTrue(self.act(initial,'undo')['removed'])
        self.assertFalse(dispatch(self.db,dict(action='voice_page'))['rows'])
    def test_supplement(self):
        record=self.add('灵感：蓝色杯子')
        amended=self.act(record,'supplement','加一个杯盖')
        self.assertEqual('蓝色杯子；加一个杯盖',self.db.execute("select body from records where kind='notes'").fetchone()[0])
        with self.assertRaises(ValueError): self.act(record,'undo')
        self.act(amended,'undo')
        self.assertEqual('蓝色杯子',self.db.execute("select body from records where kind='notes'").fetchone()[0])
    def test_profile_is_append_only_on_add(self):
        f={'项目':'兴趣爱好','内容':'游泳'}
        save(self.db,'one',entry('profile',None,'一、基本信息','兴趣爱好','测试',dict(fields=f)),'sample')
        r=self.add('个人档案，新增爱好，摄影')
        self.assertEqual('游泳；摄影',self.fields('profile')['内容'])
        self.act(r,'undo')
        self.assertEqual(f,self.fields('profile'))
    def test_ambiguous_no_update(self):
        for text in ['明天体重65公斤','体重65','体重65厘米','腰围60公斤','训练内容，计划20分钟','昨天早餐吃了什么？','我的职业是测试','体重65公斤，腰围80厘米','午餐吃面，晚餐吃米饭','个人档案，兴趣爱好是什么？']:
            self.assertEqual(1,len(self.add(text)['changed']),text)
    def test_digits(self):
        r=self.add('今天早上体重七十四点三公斤。')
        self.assertEqual('74.3',self.fields()[WEIGHT])
        self.act(r,'replace','七十三点四')
        self.assertEqual('73.4',self.fields()[WEIGHT])
    def test_lost_old_receipt(self):
        old=dict(action='append_voice',request_id=str(uuid.uuid4()),ts=1797379200000,raw='原话',content='原话')
        result=dispatch(self.db,old)
        self.assertEqual(result,self.submit(dict(old,action='note_change',mode='add')))
    def test_undo_visibility_and_reload(self):
        initial=self.add('午餐吃了面包')
        view=lambda:dispatch(self.db,dict(action='voice_page'))['rows'][0]
        self.assertTrue(view()['can_undo'])
        amended=self.act(initial,'replace','水果')
        self.assertEqual('午餐：水果',view()['content'])
        self.assertEqual('水果',self.fields()['午餐'])
        self.act(amended,'undo')
        self.assertFalse(view()['can_undo'])
        self.assertEqual('面包',self.fields()['午餐'])
    def test_old_note(self):
        dispatch(self.db,dict(action='append_voice',request_id=str(uuid.uuid4()),ts=1797379200000,raw='原话',content='原话'))
        row=dispatch(self.db,dict(action='voice_page'))['rows'][0]
        amended=self.submit(request('replace',id=row['rid'],version=row['version'],text='蓝色'))
        self.act(amended,'undo')
        self.assertEqual('原话',dispatch(self.db,dict(action='voice_page'))['rows'][0]['content'])

if __name__=='__main__': unittest.main()
