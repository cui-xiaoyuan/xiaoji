"""Real SCGI framing, separate temporary database and synthetic credentials only."""
import hashlib
import io
import json
from pathlib import Path
import secrets
import sqlite3
import tempfile
import unittest
from unittest.mock import patch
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
        status,result=gateway.handle(frame)
        self.assertEqual(expect,int(status[:3]))
        return result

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
