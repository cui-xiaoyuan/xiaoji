"""Narrow mobile journal operations. The gateway owns the transaction."""
from datetime import datetime, timedelta
from decimal import Decimal
import json
import re
import uuid
from memory import ZONE, digest, dispatch, mutate, pack, require

WEIGHT='体重（kg）'
WAIST='腰围（cm）'
COLUMNS=['日期',WEIGHT,WAIST,'早餐','午餐','晚餐','训练内容','备注']
NUMBER=re.compile(r'(?:体重|称了|体重是|称重|体重为|体重有|腰围|腰围是|腰围为)([0-9]{1,3}(?:\.[0-9]{1,2})?)(公斤|千克|kg|斤|厘米|公分|cm)?',re.I)
LABELS={'项目':'project','工作':'work','灵感':'notes','随记':'notes'}


def numeric(text):
    """Accept spoken digits and Mandarin tens/hundreds only within a measurement."""
    digits='零一二三四五六七八九'
    def convert(m):
        part=m[0].replace('两','二').replace('〇','零')
        whole,_,fract=part.partition('点')
        if not whole or any(c not in digits for c in fract) or ('点' in part and not fract):
            return part
        if '百' in whole or '十' in whole:
            if not re.fullmatch(r'(?:[一二三四五六七八九]百)?(?:[一二三四五六七八九]?十|零)?[一二三四五六七八九]?',whole):
                return part
            if re.search('百[一二三四五六七八九]$',whole): return part
            total=0
            n=0
            for c in whole:
                if c in digits: n=digits.index(c)
                else:
                    total+=(n or 1)*(100 if c=='百' else 10)
                    n=0
            value=str(total+n)
        else:
            value=''.join(str(digits.index(c)) for c in whole)
        return value+('.'+''.join(str(digits.index(c)) for c in fract) if fract else '')
    return re.sub('[零〇一二三四五六七八九两十百点]+',convert,text)

def classify(raw,ts):
    day=datetime.fromtimestamp(ts/1000,ZONE).date()
    text=re.sub(r'^(?:大肥鱼[，, ]*)?(?:(?:帮我)?(?:记一下|记录一下|记一记|记录|记下|存一下|补记))[，,：: ]*','',raw.strip())
    text=text.strip(' 。！!，,')
    match=re.fullmatch(r'(?:个人档案[，,：: ]*|(?:请)?(?:给|为)?我的个人档案(?:新增|添加|补充)[，,：: ]*)(?:新增|补充)?(?:兴趣爱好|爱好)[，,：: ]*(.{1,80})',text)
    if match and not re.search('什么|[吗呢？?]|帮我查|如何|怎么',match[1]):
        return 'profile','兴趣爱好',match[1],None
    for label,kind in LABELS.items():
        if text.startswith(label) and len(text)>len(label) and text[len(label)] in ' ：:，,':
            value=text[len(label):].lstrip(' ：:，,')
            if value: return kind,label,value,day.isoformat()
    compact=re.sub(r'[\s，,：:]','',text)
    if compact.startswith(('昨天','前天')):
        day-=timedelta(days=1 if compact.startswith('昨天') else 2)
    compact=re.sub('^(?:今天|昨天|前天)?(?:早上|早晨|今早|晨起)?(?:我的|我)?','',compact)
    m=NUMBER.fullmatch(numeric(compact))
    if m:
        weight=not compact.startswith('腰围')
        unit=(m[2] or '').lower()
        if unit in (('公斤','千克','kg','斤') if weight else ('厘米','公分','cm')):
            n=Decimal(m[1])/(2 if unit=='斤' else 1)
            if 0<n<1000:
                return 'daily',WEIGHT if weight else WAIST,format(n,'f'),day.isoformat()
    m=re.fullmatch(r'(早餐|早饭|午餐|午饭|晚餐|晚饭|训练内容)(?:吃了|吃的是|吃|是)?(.{1,500})',compact)
    if m and not re.search('计划|打算|明天|准备|[?？]|什么|没想好|想吃|建议|吗|应该|如何|多少|早餐|午餐|晚餐|早饭|午饭|晚饭|体重|腰围|训练内容',m[2]):
        return 'daily',m[1].replace('饭','餐'),m[2],day.isoformat()
    return 'voice','记录',raw,None


def snapshot(db,rid,version):
    r=db.execute('SELECT snapshot FROM revisions WHERE id=? AND version=?',(rid,version)).fetchone()
    require(r,'version_conflict')
    return json.loads(r[0])


def put_field(record,name,value):
    return dict(op='fields',id=record['id'],version=record['version'],set={name:value})


def companion(db,kind,label,value,day):
    """Return a safe addition, never overwrite an earlier measurement."""
    if kind=='daily':
        row=db.execute("SELECT * FROM records WHERE kind='daily' AND day=? AND state='current'",(day,)).fetchone()
        if not row:
            fields=dict.fromkeys(COLUMNS,'')
            fields.update({'日期':day,label:value})
            body='\n'.join(k+'：'+v for k,v in fields.items() if v)
            return dict(op='add',kind=kind,day=day,title=day,section='每日记录',body=body,extra={'fields':fields}),label
        fields=json.loads(row['extra'])['fields']
        if label not in fields: return None,'仅语音'
        column=label
        if fields[label].strip() and label in (WEIGHT,WAIST):
            column='备注'
            value='另测'+label+'：'+value
        if column not in fields: return None,'仅语音'
        prior=fields[column]
        combined=prior+('；' if prior else '')+value
        return put_field(row,column,combined),column
    if kind=='profile':
        rows=db.execute("""SELECT * FROM records WHERE kind='profile' AND state='current'
                            AND section='一、基本信息' AND title='兴趣爱好'""").fetchall()
        if len(rows)==1:
            fields=json.loads(rows[0]['extra']).get('fields',{})
            if fields.get('项目')=='兴趣爱好' and isinstance(fields.get('内容'),str):
                old=fields['内容']
                if value not in old:
                    return put_field(rows[0],'内容',old+('；' if old else '')+value),'内容'
        return None,'仅语音'
    if kind in LABELS.values():
        return dict(op='add',kind=kind,day=day,section='小记',title=label,body=value,extra={}),label
    return None,'记录'


def previous_batch(db,row):
    prior=db.execute("""SELECT q.result FROM revisions v JOIN requests q ON q.id=v.operation
        WHERE v.id=? AND v.version=?""",(row['id'],row['version'])).fetchone()
    data=json.loads(prior[0]) if prior else {}
    if data.get('mobile') and data['changed'][0]['id']==row['id']:
        return data
    return None


def target(db,req):
    r=db.execute("SELECT * FROM records WHERE id=? AND kind='voice' AND state='current'",(req['id'],)).fetchone()
    require(r and type(req['version']) is int and r['version']==req['version'],'version_conflict')
    return r


def history(db,req):
    require(set(req)=={'action','id'},'shape')
    require(db.execute("SELECT 1 FROM records WHERE id=? AND kind='voice' AND state='current'",(req['id'],)).fetchone(),'target')
    rows=db.execute("""SELECT version,created_at,snapshot FROM revisions WHERE id=? ORDER BY version DESC LIMIT 20""",(req['id'],))
    return dict(ok=True,rows=[dict(version=v,at=t,content=json.loads(r)['body']) for v,t,r in rows])


def change(db,req):
    key=req['request_id']
    require(str(uuid.UUID(key))==key,'request_key')
    prior=db.execute('SELECT digest,result FROM requests WHERE id=?',(key,)).fetchone()
    if prior:
        if prior[0]!=digest(req) and req.get('mode')=='add' and set(req)=={'action','mode','request_id','raw','content','ts'}:
            # A pre-upgrade outbox may have lost the old append acknowledgement.
            legacy={k:v for k,v in req.items() if k!='mode'}
            return dispatch(db,dict(legacy,action='append_voice'))
        require(prior[0]==digest(req),'request_reuse')
        return json.loads(prior[1])
    op=req['mode']
    base={'action','mode','request_id'}
    changes=[]
    if op=='add':
        require(set(req)==base|{'ts','raw','content'},'shape')
        ts=req['ts']
        require(type(ts)==int and 0<ts<=4102444800000,'ts')
        require(all(isinstance(req[k],str) and 0<len(req[k].strip())<=16000 and len(req[k])<=16000
                    for k in ['raw','content']),'text')
        kind,label,value,day=classify(req['raw'],ts)
        link,column=companion(db,kind,label,value,day)
        extra=dict(timestamp=ts,raw=req['raw'],client_id=key)
        if link:
            extra['mapping']=dict(kind=kind,label=label,column=column,day=day,value=value)
        changes.append(dict(op='add',kind='voice',day=datetime.fromtimestamp(ts/1000,ZONE).date().isoformat(),
            section='小记',title=label if link else '记录',body=req['raw'] if link else req['content'],extra=extra))
        if link: changes.append(link)
    else:
        require(op in ('replace','supplement','undo') and set(req)==base|{'id','version'}|({'text'} if op!='undo' else set()),'shape')
        row=target(db,req)
        batch=previous_batch(db,row)
        extra=json.loads(row['extra'])
        mapping=extra.get('mapping')
        linked=batch['changed'][1] if batch and len(batch['changed'])==2 else None
        if linked:
            other=db.execute('SELECT * FROM records WHERE id=?',(linked['id'],)).fetchone()
            require(other and other['version']==linked['version'] and other['state']=='current','version_conflict')
        require(bool(mapping)==bool(linked),'version_conflict')
        if op=='undo':
            require(batch and batch['operation']!='undo','cannot_undo')
            for item in batch['changed']:
                v=item['version']
                changes.append(dict(op='retract',**item) if v==1 else dict(op='restore',restore_version=v-1,**item))
        else:
            text=req['text']
            require(isinstance(text,str) and 0<len(text.strip())<=16000,'text')
            text=text.strip()
            content=row['body']+'；'+text if op=='supplement' else text
            if mapping:
                label=mapping['label']
                old=mapping['value']
                if label in (WEIGHT,WAIST):
                    require(op=='replace','numeric_only')
                    unit='公斤' if label==WEIGHT else '厘米'
                    name='体重' if label==WEIGHT else '腰围'
                    short=numeric(text.strip(' 。！!'))
                    if re.fullmatch(r'(?:体重|腰围)?[0-9]+(?:\.[0-9]{1,2})?',short): short+=unit
                    if not re.search('体重|腰围|称',short): short=name+short
                    k,l,new,d=classify(short,extra['timestamp'])
                    require(k=='daily' and l==label,'number')
                    content=mapping['day']+' '+name+new+unit
                else:
                    if op=='replace':
                        text=re.sub(r'^'+re.escape(label)+r'[：:，, ]+', '',text)
                        require(text.strip(),'text')
                    new=old+'；'+text if op=='supplement' else text
                    content=label+'：'+new
                if other['kind'] in ('daily','profile'):
                    col=mapping['column']
                    current=json.loads(other['extra'])['fields'][col]
                    require(current.endswith(old),'version_conflict')
                    changes.append(put_field(other,col,current[:-len(old)]+new))
                else:
                    require(other['body']==old,'version_conflict')
                    changes.append(dict(op='edit',**linked,set={'body':new}))
                mapping['value']=new
            require(len(content)<=16000,'too_long')
            changes.insert(0,dict(op='edit',id=row['id'],version=row['version'],set={'body':content,'extra':extra}))
    result=mutate(db,dict(action='mutate',request_id=key,changes=changes))
    voice=result['changed'][0]
    saved=snapshot(db,voice['id'],voice['version'])
    result.update(mobile=True,operation=op,category=saved['title'],removed=saved['state']=='retracted',
                  summary=saved['body'] if saved['state']=='current' else '')
    db.execute('UPDATE requests SET digest=?,result=? WHERE id=?',(digest(req),pack(result),key))
    return result
