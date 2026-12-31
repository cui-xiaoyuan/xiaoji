"""Real SCGI framing, separate temporary database and synthetic credentials only."""
import hashlib
import io
import json
from pathlib import Path
import secrets
import sqlite3
import tempfile
import unittest
from unittest.mock import Mock, patch
import uuid

import gateway

class GatewayTest(unittest.TestCase):
    def setUp(self):
        temp=tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        root=Path(temp.name)
        db=root/'test.sqlite3'
        with sqlite3.connect(db) as c:
            c.executescript(Path(__file__).with_name('schema.sql').read_text())
        c.close()
        self.tokens={}
        for role in ('phone','mirror'):
            token=secrets.token_hex(32)
            self.tokens[role]=token
            (root/(role+'.sha256')).write_text(hashlib.sha256(token.encode()).hexdigest())
        scope=patch.multiple(gateway,DB=db,CLIENTS=root)
        scope.start()
        self.addCleanup(scope.stop)

    def send(self,role='phone',expect=200,**args):
        data=json.dumps(args,ensure_ascii=False).encode()
        auth='Bearer '+role+'.'+self.tokens[role]
        header=('CONTENT_LENGTH\0'+str(len(data))+'\0SCGI\0'+'1\0HTTP_AUTHORIZATION\0'+auth+'\0').encode()
        frame=io.BytesIO(str(len(header)).encode()+b':'+header+b','+data)
        conn=Mock()
        conn.makefile.return_value=frame
        gateway.serve(conn)
        header,body=conn.sendall.call_args.args[0].split(b'\r\n\r\n',1)
        self.assertEqual(expect,int(header.split()[1]))
        return json.loads(body)

    def test_raw_first_then_guarded_formatting(self):
        raw='帮我记一下，蓝色文件夹放在第3层'
        neat='蓝色文件夹放在第3层。'
        add=dict(action='note_change',mode='add',request_id=str(uuid.uuid4()),
                 raw=raw,content=raw,ts=1797379200000)
        original=self.send(**add)
        first=original['changed'][0]
        self.assertEqual(1,len(original['changed']))
        self.assertEqual(raw,self.send(action='voice_page')['rows'][0]['content'])
        edit=dict(action='note_change',mode='replace',request_id=str(uuid.uuid4()),text=neat,**first)
        formatted=self.send(**edit)
        self.assertEqual(formatted,self.send(**edit))
        self.assertEqual(original,self.send(**add))
        self.send(expect=409,**dict(edit,text='另一个版本',request_id=str(uuid.uuid4())))
        voice,=self.send(action='voice_page')['rows']
        self.assertEqual((add['request_id'],first['id'],2,raw,neat),
                         (voice['id'],voice['rid'],voice['version'],voice['raw'],voice['content']))
        self.assertEqual([neat,raw],[r['content'] for r in self.send(action='note_history',id=voice['rid'])['rows']])
        self.send(action='note_change',mode='undo',request_id=str(uuid.uuid4()),**formatted['changed'][0])
        self.assertEqual(raw,self.send(action='voice_page')['rows'][0]['content'])

    def note(self,body):
        return self.send(action='note_change',mode='add',request_id=str(uuid.uuid4()),
                         raw=body,content=body,ts=1797379200000)['changed'][0]

    def find(self,query='',purpose='manage',**kw):
        return self.send(action='assistant_find',purpose=purpose,query=query,**kw)

    def update(self,mode,**kw):
        return dict(action='assistant_change',mode=mode,confirmed=True,request_id=str(uuid.uuid4()),**kw)

    def test_labels_are_searchable_versioned_and_correctable(self):
        raw='帮我记一下，今天下班晚，没健身，晚上吃了一碗面，最近睡眠质量不太好。'
        first=self.note(raw)
        tags=[dict(quote=q,category=c,state=s) for q,c,s in [
            ('今天下班晚','工作','已发生'),('没健身','训练','未发生'),
            ('晚上吃了一碗面','饮食','已发生'),('最近睡眠质量不太好','睡眠','自述')]]
        req=dict(action='classify_note',origin='Model',revision=0,tags=tags,**first)
        self.send('mirror',403,**req)
        self.send(expect=400,**dict(req,tags=tags[1:]))
        self.send(expect=400,**dict(req,tags=[dict(tags[0],quote='编造的内容')]+tags[1:]))
        result=self.send(**req)
        self.assertEqual(result,self.send(**req))
        self.assertEqual(tags,self.send(action='voice_page')['rows'][0]['tags'])
        self.assertEqual(0,self.find(purpose='category',category='训练',status='已发生')['total'])
        hit=self.find(purpose='category',category='训练',status='未发生')
        self.assertEqual(raw,hit['rows'][0]['body'])
        self.assertEqual([tags[1]],hit['rows'][0]['tags'])
        self.assertEqual(1,self.find('最近饮食怎么样','answer')['total'])
        self.send(**dict(req,origin='User',revision=1,tags=[dict(tags[0],category='生活')]+tags[1:]))
        self.send(expect=409,**req)
        self.send(**self.update('replace',field='',text='更正后的内容',**first))
        self.send(expect=409,**req)
        self.assertEqual(0,self.find(purpose='category',category='睡眠')['total'])
        self.assertEqual(raw,self.send(action='voice_page')['rows'][0]['raw'])

    def test_assistant_scoped_crud_and_confirmations(self):
        add=self.update('add',kind='project',text='制作花架',day='2026-12-08')
        self.send('mirror',403,**add)
        self.send(expect=400,**dict(add,confirmed=False))
        self.send(expect=400,**dict(add,kind='other'))
        first=self.send(**add)['changed'][0]
        self.assertEqual(first,self.send(**add)['changed'][0])
        self.assertEqual(1,self.find('花架')['total'])
        edit=self.update('replace',field='',text='设计花架',**first)
        self.send(expect=400,**dict(edit,confirmed=False))
        second=self.send(**edit)['changed'][0]
        self.assertEqual('设计花架',self.find('花架')['rows'][0]['body'])
        self.send(expect=409,**self.update('delete',field='',**first))
        remove=self.update('delete',field='',**second)
        self.send(expect=400,**dict(remove,confirmed=False))
        self.assertEqual(self.send(**remove),self.send(**remove))
        self.assertEqual(0,self.find('花架')['total'])
        self.assertEqual(0,self.find('花架','answer')['total'])

    def test_fields_and_sensitive_context(self):
        self.note('体重72公斤')
        self.note('我的项目备用码是秘密内容')
        self.assertEqual(0,self.find('项目','answer')['total'])
        row=self.find(kind='daily')['rows'][0]
        who=dict(id=row['id'],version=row['version'])
        self.send(expect=400,**self.update('replace',field='日期',text='2000-01-01',**who))
        self.send(expect=400,**self.update('replace',field='体重（kg）',text='不清楚',**who))
        saved=self.send(**self.update('replace',field='体重（kg）',text='71.5',**who))['changed'][0]
        self.assertEqual('71.5',self.find(kind='daily')['rows'][0]['fields']['体重（kg）'])
        self.send(**self.update('delete',field='体重（kg）',**saved))
        self.assertEqual('',self.find(kind='daily')['rows'][0]['fields']['体重（kg）'])

    def test_delete_one_linked_entry_and_avoid_stale_facts(self):
        first=self.note('早餐吃了面包')
        self.send(**self.update('delete',field='',**first))
        self.assertEqual(0,self.find('面包')['total'])
        self.assertEqual(0,self.send(action='voice_page')['rows'].__len__())

    def test_linked_edited_note_delete_preserves_older_fields(self):
        self.note('体重72公斤')
        first=self.note('早餐吃了面包')
        updated=self.send(**self.update('replace',field='',text='燕麦',**first))['changed'][0]
        self.send(**self.update('delete',field='',**updated))
        daily=self.find(kind='daily')['rows'][0]
        self.assertEqual('',daily['fields']['早餐'])
        self.assertEqual('72',daily['fields']['体重（kg）'])
        self.assertEqual(0,self.find('燕麦')['total'])

    def test_changed_companion_never_reappears_in_answers(self):
        first=self.note('早餐吃了面包')
        updated=self.send(**self.update('replace',field='',text='燕麦',**first))['changed'][0]
        row=self.find(kind='daily')['rows'][0]
        self.send(**self.update('replace',field='早餐',text='牛奶',id=row['id'],version=row['version']))
        self.assertEqual(0,self.find('燕麦','answer')['total'])
        self.send(expect=409,**self.update('delete',field='',**updated))
        self.assertEqual(1,self.find('牛奶')['total'])

    def test_portrait_confirmation_is_an_append_with_retry_and_history(self):
        original = self.note('个人画像，偏好，喜欢喝茶')
        observation = self.note('我现在不喜欢喝茶了')
        before = self.send('mirror',action='sync_page',after=0,stamp='')
        text = '个人画像，偏好，不喜欢喝茶'
        req = dict(action='note_change',mode='add',request_id=str(uuid.uuid4()),
                   raw=text,content=text,ts=1797379260000)
        receipt = self.send(**req)
        self.assertEqual(receipt,self.send(**req))
        change, = receipt['changed']
        after = self.send('mirror',action='sync_page',after=before['after'],stamp=before['stamp'])
        item, = after['changes']
        self.assertEqual((change['id'],'voice',text),(item['id'],item['kind'],item['body']))
        self.assertEqual(3,after['count'])
        for row,expected in [(original,'个人画像，偏好，喜欢喝茶'),(observation,'我现在不喜欢喝茶了')]:
            history = self.send(action='note_history',id=row['id'])['rows']
            self.assertEqual([expected],[r['content'] for r in history])

    def test_roundtrip(self):
        q=dict(action='note_change',mode='add',request_id=str(uuid.uuid4()),
               raw='今天早上体重七十四点三公斤',content='示例',ts=1797379200000)
        self.send('mirror',403,**q)
        self.send(expect=403,action='mutate')
        self.send(expect=403,action='sync_page')
        first=self.send(**q)
        self.assertEqual(first,self.send(**q))
        self.assertEqual(2,len(first['changed']))
        voice=self.send(action='voice_page')['rows'][0]
        self.assertTrue(voice['can_undo'])
        sync=self.send('mirror',action='sync_page',after=0,stamp='')
        self.assertEqual(2,sync['count'])
        second=self.send(action='note_change',mode='replace',id=voice['rid'],version=voice['version'],
                         text='73.4',request_id=str(uuid.uuid4()))
        self.assertEqual(2,len(second['changed']))
        page=self.send('mirror',action='sync_page',after=sync['after'],stamp=sync['stamp'])
        self.assertEqual('73.4',next(r['extra']['fields']['体重（kg）'] for r in page['changes'] if r['kind']=='daily'))
        self.send(action='note_change',mode='undo',request_id=str(uuid.uuid4()),**second['changed'][0])
        history=self.send(action='note_history',id=voice['rid'])['rows']
        self.assertEqual([3,2,1],[r['version'] for r in history])
        self.assertEqual(history[-1]['content'],history[0]['content'])
        self.assertFalse(self.send(action='voice_page')['rows'][0]['can_undo'])

if __name__=='__main__': unittest.main()
