"""Versioned assistant operations. The gateway owns the transaction and checks the phone role."""
from datetime import date
import json
import re
import uuid

from memory import digest, mutate, pack, require
import phone_notes

TOPICS = set('工作 项目 训练 饮食 睡眠 身体状态 心情 收支 物品位置 偏好 灵感 生活 其他'.split())
STATES = set('已发生 未发生 计划 自述 待核实'.split())
KINDS = {'voice':'个人记录', 'work':'工作', 'project':'项目', 'notes':'随记', 'daily':'每日记录',
         'fitness':'训练资料', 'profile':'个人档案', 'metric':'测量'}
SECRETS = re.compile(r'密码|密钥|私钥|验证码|口令|备用码|银行卡|身份证|[0-9]{8,}|[A-Za-z0-9_-]{28,}|@')
DELIMITERS = re.compile(r'[，,；;。！？!?\s]+')
LEAD = re.compile(r'^(?:请)?(?:帮我|给我)?(?:记录一下|记一下|记一记|记录|记下来|记下|存一下|备忘|补记)[，,：: ]*')
GROUPS = {
    '训练': '健身|训练|锻炼|运动|推胸|增肌|减脂|深蹲|力量|练背|练胸',
    '身体状态': '身体|手术|不适|限制|体重|腰围|康复|病史|疼痛|受限',
    '睡眠': '睡眠|睡觉|睡了|睡得|失眠|熬夜|睡不着|作息',
    '饮食': '饮食|吃了|早餐|午餐|晚餐|早饭|午饭|晚饭|吃什么|喝水',
    '工作': '工作|上班|下班|加班|开会|值班|出差',
    '项目': '项目|开发|代码|网站|程序|上线|应用',
    '偏好': '偏好|爱好|习惯|喜欢|讨厌|兴趣',
    '心情': '情绪|心情|开心|焦虑|难过',
    '收支': '收支|开销|消费|花了|花销|收入|支出',
    '物品位置': '在哪|放哪|放在|放到|钥匙|抽屉',
}
GROUPS = {name: re.compile(pattern) for name, pattern in GROUPS.items()}


def migrate(db):
    db.execute("""CREATE TABLE IF NOT EXISTS assistant_labels(
        id TEXT NOT NULL REFERENCES records(id), version INTEGER NOT NULL,
        origin TEXT NOT NULL, tags TEXT NOT NULL, rev INTEGER NOT NULL,
        PRIMARY KEY(id,version))""")


def has_labels(db):
    return bool(db.execute("SELECT 1 FROM sqlite_master WHERE type='table' AND name='assistant_labels'").fetchone())


def labels(db, rid, version):
    row = db.execute('SELECT * FROM assistant_labels WHERE id=? AND version=?',(rid,version)).fetchone()
    return dict(tags=json.loads(row['tags']),origin=row['origin'],revision=row['rev']) if row else {}


def page_labels(db, result):
    if has_labels(db):
        for r in result['rows']:
            r.update(labels(db,r['rid'],r['version']))
    return result


def target(db, req):
    row=db.execute("SELECT * FROM records WHERE id=? AND state='current'",(req['id'],)).fetchone()
    require(row and type(req['version']) is int and row['version']==req['version'],'version_conflict')
    require(row['kind'] in KINDS,'unsupported_kind')
    return row


def classify(db, req):
    require(set(req)=={'action','id','version','revision','tags','origin'},'shape')
    row=target(db,req)
    require(row['kind']=='voice' and req['origin'] in ('Model','User','Local'),'origin')
    tags=req['tags']
    require(isinstance(tags,list) and 1<=len(tags)<=32,'tags')
    for t in tags:
        require(set(t)=={'category','state','quote'} and t['category'] in TOPICS and t['state'] in STATES
                and isinstance(t['quote'],str) and t['quote'].strip() and t['quote'] in row['body'],'tag')
    cursor=0
    for t in tags:
        at=row['body'].find(t['quote'],cursor)
        require(at>=cursor,'quote_order')
        cursor=at+len(t['quote'])
    clean=lambda s: DELIMITERS.sub('',s)
    require(clean(''.join(t['quote'] for t in tags))==clean(LEAD.sub('',row['body'])),'quote_coverage')
    migrate(db)
    old=labels(db,row['id'],row['version'])
    if old.get('tags')==tags and old.get('origin')==req['origin']:
        return dict(ok=True,**old)
    require(type(req['revision']) is int and req['revision']==old.get('revision',0),'version_conflict')
    require(req['origin']=='User' or old.get('origin')!='User','version_conflict')
    db.execute('INSERT OR REPLACE INTO assistant_labels VALUES(?,?,?,?,?)',
               (row['id'],row['version'],req['origin'],pack(tags),req['revision']+1))
    return dict(ok=True,revision=req['revision']+1,tags=tags,origin=req['origin'])


def find(db,req):
    require(set(req)<= {'action','query','purpose','start','end','category','status','kind','offset'} and
            isinstance(req['query'],str) and len(req['query'])<=1000,'query')
    ai=req['purpose']=='answer'
    require(req['purpose'] in ('answer','manage','category'),'purpose')
    start,end=req.get('start',''),req.get('end','9999-12-31')
    for day in [start,end]:
        if day: require(date.fromisoformat(day).isoformat()==day,'day')
    category,status,kind=(req.get(k,'') for k in ('category','status','kind'))
    offset=req.get('offset',0)
    require(type(offset) is int and 0<=offset<=100000 and (not category or category in TOPICS)
            and (not status or status in STATES) and (not kind or kind in KINDS),'filter')
    q=req['query'].lower().strip()
    words=set(re.findall('[a-z0-9]{2,}',q))
    words.update(q[i:i+2] for i in range(len(q)-1) if re.fullmatch('[一-龥]{2}',q[i:i+2]))
    words-=set('我的 最近 记得 记录 今天 现在 上次 之前 怎么 什么 哪些 时候 结合 一下 可以 能不 不能 我想 有没有'.split())
    topics={name for name,r in GROUPS.items() if r.search(q)}
    if '训练' in topics: topics.add('身体状态')
    general=bool(re.search('近况|最近.{0,4}(怎么样|状态|情况)|个人情况|我的一天',q)) and not topics
    label_table=has_labels(db)
    matches=[]
    for r in db.execute("""SELECT rowid,* FROM records WHERE state='current'
                           ORDER BY day DESC,updated_at DESC,rowid DESC"""):
        if r['kind'] not in KINDS or kind and r['kind']!=kind: continue
        if r['day'] and not start<=r['day']<=end and not (ai and r['kind'] in ('profile','fitness')): continue
        if not r['day'] and start and not ai: continue
        meta=labels(db,r['id'],r['version']) if label_table and r['kind']=='voice' else {}
        tags=[t for t in meta.get('tags',[]) if (not category or category==t['category']) and (not status or status==t['state'])]
        if (category or status) and not tags: continue
        content=r['body']
        if r['kind']=='voice' and req['purpose']!='manage':
            # Never ground an answer in a companion value since corrected or removed.
            mapping=json.loads(r['extra']).get('mapping')
            if mapping:
                batch=phone_notes.previous_batch(db,r)
                if not batch or len(batch['changed'])!=2: continue
                peer=db.execute("SELECT * FROM records WHERE id=? AND state='current'",
                                (batch['changed'][1]['id'],)).fetchone()
                if not peer: continue
                value=json.loads(peer['extra']).get('fields',{}).get(mapping['column'],peer['body'])
                if mapping['value'] not in value: continue
        title=r['title'] or KINDS[r['kind']]
        text=' '.join([KINDS[r['kind']],title,content]+[t['category']+t['state'] for t in tags]).lower()
        if ai and SECRETS.search(text): continue
        exact=bool(q and q in text)
        hits=sum(w in text for w in words)
        common=sum(bool(GROUPS[k].search(text) or k in text) for k in topics)
        if ai:
            if not (exact or hits or common or general): continue
        elif q and not exact: continue
        score=(15*exact+min(hits,12)+common*4+(4 if common and r['kind']=='profile' else 0)) if ai else 0
        fields=json.loads(r['extra']).get('fields',{}) if not ai else {}
        if req['purpose']=='category' and SECRETS.search(text): continue
        entry=dict(id=r['id'],version=r['version'],kind=r['kind'],title=title[:100],day=r['day'] or '',
                   body=content[:450] if ai else content,fields=fields,tags=tags)
        matches.append((score,entry))
    matches.sort(key=lambda m:-m[0])
    limit=10 if ai else 20
    rows=[]
    size=0
    for _,item in matches[offset:offset+limit]:
        if rows and size+len(pack(item))>120000: break
        rows.append(item)
        size+=len(pack(item))
    return dict(ok=True,rows=rows,total=len(matches))


def change(db,req):
    key=req['request_id']
    require(str(uuid.UUID(key))==key and req['confirmed'] is True,'confirmation')
    base={'action','mode','request_id','confirmed'}
    previous=db.execute('SELECT digest,result FROM requests WHERE id=?',(key,)).fetchone()
    if previous:
        require(previous['digest']==digest(req),'request_reuse')
        return json.loads(previous['result'])
    mode=req['mode']
    require(mode in ('add','replace','delete'),'mode')
    if mode!='delete':
        body=req['text']
        require(isinstance(body,str) and body.strip() and len(body)<=16000,'text')
        body=body.strip()
    if mode=='add':
        require(set(req)==base|{'kind','day','text'} and req['kind'] in ('work','project','notes'),'add')
        require(date.fromisoformat(req['day']).isoformat()==req['day'],'date')
        operation=dict(op='add',kind=req['kind'],section='小记',title=KINDS[req['kind']],body=body,day=req['day'])
    else:
        require(set(req)==base|{'id','version','field'}|({'text'} if mode=='replace' else set()),'shape')
        row=target(db,req)
        extra=json.loads(row['extra'])
        field=req['field']
        where=dict(id=row['id'],version=row['version'])
        if row['kind']=='voice' and extra.get('mapping'):
            require(not field,'linked_record')
            if mode=='delete' and row['version']>1:
                # Revert only an uninterrupted series of changes owned by this note.
                original=phone_notes.previous_batch(db,dict(id=row['id'],version=1))
                last=phone_notes.previous_batch(db,row)
                require(original and last and len(original['changed'])==len(last['changed'])==2,'version_conflict')
                start=original['changed'][1]
                end=last['changed'][1]
                require(start['id']==end['id'] and end['version']-start['version']==row['version']-1,
                        'version_conflict')
                restore=(dict(op='retract',**end) if start['version']==1 else
                         dict(op='restore',restore_version=start['version']-1,**end))
                result=mutate(db,dict(action='mutate',request_id=key,changes=[dict(op='retract',**where),restore]))
                db.execute('UPDATE requests SET digest=? WHERE id=?',(digest(req),key))
                return result
            linked=dict(action='note_change',mode='undo' if mode=='delete' else 'replace',
                        request_id=key,**where)
            if mode=='replace': linked['text']=body
            result=phone_notes.change(db,linked)
            db.execute('UPDATE requests SET digest=? WHERE id=?',(digest(req),key))
            return result
        if field:
            require(field in extra.get('fields',{}) and field not in ('日期','项目'),'field')
            if field in (phone_notes.WEIGHT,phone_notes.WAIST) and mode=='replace':
                require(re.fullmatch(r'\d{1,3}(?:\.\d{1,2})?',body) and 0<float(body)<1000,'measurement')
            operation=dict(op='fields',set={field:'' if mode=='delete' else body},**where)
        elif mode=='delete':
            operation=dict(op='retract',**where)
        else:
            require('fields' not in extra and row['kind']!='metric','field_required')
            operation=dict(op='edit',set={'body':body},**where)
    result=mutate(db,dict(action='mutate',request_id=key,changes=[operation]))
    db.execute('UPDATE requests SET digest=? WHERE id=?',(digest(req),key))
    return result
