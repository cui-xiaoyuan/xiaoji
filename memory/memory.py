"""Private, single-request SQLite memory store. Only reachable via SSH stdin."""
from collections import Counter
from datetime import date, datetime
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import sqlite3
import sys
import uuid
from xml.etree import ElementTree as ET
from zoneinfo import ZoneInfo

DB = Path('/var/lib/xiaoji/memory.sqlite3')
ZONE = ZoneInfo('Asia/Shanghai')
LABELS = {'今日完成','进行中','问题与风险','明日计划','今日进展','在做的事','想法与决定','下一步'}
COLUMNS = 'kind day section title body extra state'.split()


def pack(obj):
    return json.dumps(obj, sort_keys=True, ensure_ascii=False, separators=(',',':'), allow_nan=False)


def digest(obj):
    return sha256(pack(obj).encode()).hexdigest()


def require(condition, reason):
    if not condition:
        raise ValueError(reason)


def text(element):
    return ''.join(element.itertext()).strip()


def render(element):
    return '\n'.join(filter(None, (text(child) for child in element))) or text(element)


def parse_day(section, month):
    if re.fullmatch(r'\d{4}-\d{2}-\d{2}',section):
        return date.fromisoformat(section).isoformat()
    m = re.fullmatch(r'(?:(\d{4})[-/年]\s*)?(\d{1,2})\s*[-/月]\s*(\d{1,2})\s*日?(?:\s*星期[一二三四五六日天])?',section)
    if m and (m[1] or month):
        return date(int(m[1] or month[:4]),int(m[2]),int(m[3])).isoformat()


def entry(kind, day, section, title, body, extra, state='current'):
    return dict(kind=kind,day=day,section=section,title=title,body=body,extra=extra,state=state)


def project(source):
    doc, kind = source['body'], source['kind']
    if kind == 'voice':
        for rid,r in doc['rows'].items():
            day = datetime.fromisoformat(r['时间']).astimezone(ZONE).date().isoformat() if r['时间'] else None
            yield rid,entry('voice',day,'小记',r['类型'] or '记录',r['内容'] or r['原文'] or '',r)
        return
    root = ET.fromstring('<root>'+doc['content']+'</root>')
    month = doc['title'] if re.fullmatch(r'\d{4}-\d{2}',doc['title']) else None
    section, day, label = [], None, ''
    for pos,node in enumerate(root):
        tag, value = node.tag, text(node)
        if tag in ('title','hr','sub-page-list'):
            if tag=='hr':
                day,label=None,''
            continue
        if re.fullmatch(r'h[1-9]',tag):
            level = int(tag[1])
            section=[(n,v) for n,v in section if n<level]+[(level,value)]
            if level<=2:
                day, label=parse_day(value,month),''
            continue
        if month and value in LABELS:
            label=value
            continue
        path = ' / '.join(v for _,v in section)
        bid = node.get('id') or next((x.get('id') for x in node.iter() if x.get('id')),f'pos-{pos}')
        state = 'reference' if ((kind in ('work','project','notes') and not day)
                 or (kind=='fitness' and not path.endswith('每日记录'))) else 'current'
        if tag=='table':
            header=[text(c) for c in node.findall('./thead/tr')[-1]]
            require(len(set(header))==len(header),'nonunique_header')
            for i,tr in enumerate(node.findall('./tbody/tr')):
                cells=[render(c) for c in tr]
                require(len(cells)==len(header),'row_width')
                fields=dict(zip(header,cells))
                rowkey=next((x.get('id') for x in tr.iter() if x.get('id')),str(i))
                rowday=parse_day(fields.get('日期',''),month) or day
                name=kind
                if kind=='fitness' and path.endswith('每日记录'):
                    name='daily'
                    require(rowday,'invalid_day')
                extra={'fields':fields,'label':label,'table_id':bid}
                summary='\n'.join(k+'：'+v for k,v in fields.items() if v.strip())
                yield bid+'/'+rowkey,entry(name,rowday,path,cells[0],summary,extra,state)
        elif value:
            extra={'tag':tag,'attributes':node.attrib,'links':[x.get('href') for x in node.iter('a')]}
            yield bid,entry(kind,day,path,label,render(node) if tag in ('ul','ol') else value,extra,state)


def metrics(record):
    if record['kind']=='daily':
        fields=record['extra']['fields']
        for key,metric,unit in [('体重（kg）','weight','kg'),('腰围（cm）','waist','cm')]:
            raw=fields.get(key,'').strip()
            m=re.fullmatch(r'([0-9]+(?:\.[0-9]+)?)\s*(?:'+unit+')?',raw,re.I)
            if m:
                yield metric,m[1],unit,''
    elif record['kind']=='metric':
        info=record['extra']
        require(re.fullmatch('[a-z][a-z0-9_]{0,62}',info['metric']),'metric')
        require(re.fullmatch(r'-?\d{1,14}(?:\.\d{1,8})?',info['value']),'value')
        require(record['day'] and info['unit'],'unit')
        yield info['metric'],info['value'],info['unit'],info.get('qualifier','')


def save(db,rid,record,operation,origin=(None,None,None)):
    current=db.execute('SELECT * FROM records WHERE id=?',(rid,)).fetchone()
    version=current['version']+1 if current else 1
    values=[pack(record[k]) if k=='extra' else record[k] for k in COLUMNS]
    if current:
        db.execute('''UPDATE records SET kind=?, day=?, section=?, title=?, body=?, extra=?, state=?,
            version=?, updated_at=CURRENT_TIMESTAMP,source_revision=coalesce(?,source_revision) WHERE id=?''',
            [*values,version,origin[2],rid])
    else:
        db.execute('''INSERT INTO records(id,source,origin_key,source_revision,kind,day,section,title,body,extra,state,version)
            VALUES(?,?,?,?,?,?,?,?,?,?,?,?)''',[rid,*origin,*values,version])
    db.execute('DELETE FROM measurements WHERE id=?',(rid,))
    if record['state']=='current':
        db.executemany('INSERT INTO measurements VALUES(?,?,?,?,?)',[(rid,*m) for m in metrics(record)])
    db.execute('INSERT INTO revisions(id,version,operation,snapshot) VALUES(?,?,?,?)',
               (rid,version,operation,pack(record)))
    return version


def projection(item):
    values={}
    for key,rec in project(item):
        require(key not in values,'duplicate_origin')
        values[key]=rec
    return values


def ingest(db,request):
    require(digest(request['checks'])==request['manifest'],'manifest')
    require(len(request['sources'])==len(request['checks']),'source_count')
    for item in request['sources']:
        src,rev,body=item['source'],item['revision'],item['body']
        h=digest(body)
        require([rev,h]==request['checks'][src],'checksum')
        prior=db.execute('''SELECT a.* FROM archives a JOIN sources s USING(source,revision)
                            WHERE a.source=?''',(src,)).fetchone()
        old={}
        if prior:
            if (prior['revision'],prior['sha256'])==(rev,h):
                continue
            require(request['action']=='reconcile','source_changed')
            require(rev>prior['revision'] and item['kind']==prior['kind'],'unexpected_revision')
            old=projection(dict(prior)|{'body':json.loads(prior['body'])})
        new=projection(item)
        require(old.keys()<=new.keys(),'source_removal_needs_review')
        db.execute('INSERT INTO archives(source,revision,kind,body,sha256) VALUES(?,?,?,?,?)',
                   (src,rev,item['kind'],pack(body),h))
        db.execute('''INSERT INTO sources(source,revision) VALUES(?,?)
                      ON CONFLICT(source) DO UPDATE SET revision=excluded.revision''',(src,rev))
        for key,record in new.items():
            if old.get(key)==record:
                continue
            rid=str(uuid.uuid5(uuid.NAMESPACE_URL,src+'/'+key))
            current=db.execute('SELECT * FROM records WHERE id=?',(rid,)).fetchone()
            if key in old:
                require(current and record_data(current)==old[key],'parallel_edit')
            else:
                require(not current,'origin_conflict')
                if record['kind']=='daily':
                    require(not db.execute("""SELECT 1 FROM records WHERE kind='daily'
                            AND state='current' AND day=?""",(record['day'],)).fetchone(),'day_conflict')
            save(db,rid,record,'import',(src,key,rev))
    result=audit(db,request)
    db.execute('INSERT OR IGNORE INTO migrations(manifest,sources,entries) VALUES(?,?,?)',
               (request['manifest'],result['sources'],result['entries']))
    return result


def audit(db,request):
    require(db.execute('PRAGMA integrity_check').fetchone()[0]=='ok','integrity')
    require(not db.execute('PRAGMA foreign_key_check').fetchone(),'references')
    checks, counts, measures = {},Counter(),0
    for row in db.execute('SELECT a.* FROM archives a JOIN sources s USING(source,revision)'):
        body=json.loads(row['body'])
        checks[row['source']]=[row['revision'],digest(body)]
        require(checks[row['source']][1]==row['sha256'],'archive')
        expected=projection(dict(row)|{'body':body})
        actual={r[0]:json.loads(r[1]) for r in db.execute('''SELECT origin_key,snapshot
            FROM records r JOIN revisions v ON v.id=r.id AND v.version=(
            SELECT max(version) FROM revisions WHERE id=r.id AND operation='import')
            WHERE source=?''',(row['source'],))}
        require(actual==expected,'projection')
        for rec in expected.values():
            counts[rec['kind']]+=1
            measures+=len(list(metrics(rec)))
    require(checks==request['checks'] and digest(checks)==request['manifest'],'source_mismatch')
    for row in db.execute('''SELECT records.*,snapshot FROM records LEFT JOIN revisions USING(id,version)'''):
        data={k:row[k] for k in COLUMNS}
        data['extra']=json.loads(data['extra'])
        require(pack(data)==row['snapshot'],'current_version')
        stored=sorted(tuple(x) for x in db.execute('SELECT metric,value_text,unit,qualifier FROM measurements WHERE id=?',(row['id'],)))
        require(stored==(sorted(metrics(data)) if row['state']=='current' else []),'measurements')
    return dict(ok=True,manifest=digest(checks),sources=len(checks),entries=sum(counts.values()),
                categories=dict(counts),numeric_fields=measures)


def record_data(row):
    return {k:json.loads(row[k]) if k=='extra' else row[k] for k in COLUMNS}


def validate_record(rec):
    require(set(rec)==set(COLUMNS),'bad_fields')
    require(rec['state'] in ('current','reference','superseded','retracted'),'bad_state')
    require(isinstance(rec['extra'],dict) and all(isinstance(rec[k],str) for k in
            ('kind','section','body','title')),'bad_content')
    require(re.fullmatch('[a-z][a-z0-9_]{0,62}',rec['kind']),'bad_kind')
    if rec['day'] is not None:
        require(date.fromisoformat(rec['day']).isoformat()==rec['day'],'bad_date')
    if rec['kind']=='daily':
        require(rec['day'] and rec['day']==rec['extra']['fields']['日期'],'daily_date')
    require(len(pack(rec))<=250000,'too_large')


def mutate(db,req):
    key=req['request_id']
    require(str(uuid.UUID(key))==key,'request_key')
    previous=db.execute('SELECT digest,result FROM requests WHERE id=?',(key,)).fetchone()
    if previous:
        require(previous[0]==digest(req),'request_reuse')
        return json.loads(previous[1])
    changes=req['changes']
    require(1<=len(changes)<=100,'batch_size')
    result=[]
    seen=set()
    for change in changes:
        op=change['op']
        if op=='add':
            rid=str(uuid.uuid4())
            rec=entry(change['kind'],change.get('day'),change.get('section',''),
                      change.get('title',''),change['body'],change.get('extra',{}),
                      change.get('state','current'))
            require(rec['kind']!='daily' or not db.execute("""SELECT 1 FROM records
                    WHERE kind='daily' AND day=? AND state='current'""",(rec['day'],)).fetchone(),'day_exists')
        else:
            rid=change['id']
            row=db.execute('SELECT * FROM records WHERE id=?',(rid,)).fetchone()
            require(row and row['version']==change['version'],'version_conflict')
            rec=record_data(row)
            if op=='restore':
                prior=db.execute('SELECT snapshot FROM revisions WHERE id=? AND version=?',
                                 (rid,change['restore_version'])).fetchone()
                require(prior,'missing_version')
                rec=json.loads(prior[0])
            elif op=='retract':
                rec['state']='retracted'
            elif op=='supersede':
                rec['state']='superseded'
            elif op=='fields':
                fields=rec['extra']['fields']
                require(change['set'] and change['set'].keys()<=fields.keys() and
                        '日期' not in change['set'],'invalid_column')
                fields.update(change['set'])
                if rec['kind']!='daily' and rec['title'] in change['set']:
                    rec['title']=change['set'][rec['title']]
                rec['body']='\n'.join(k+'：'+v for k,v in fields.items() if v.strip())
            elif op=='edit':
                require(change['set'] and change['set'].keys()<={'day','section','title','body','extra'}
                        and 'fields' not in rec['extra'],'invalid_edit')
                rec.update(change['set'])
            else:
                raise ValueError('unknown_op')
        require(rid not in seen,'repeated_id')
        seen.add(rid)
        validate_record(rec)
        if rec['kind']=='daily' and rec['state']=='current':
            require(not db.execute("""SELECT 1 FROM records WHERE id<>? AND kind='daily'
                    AND day=? AND state='current'""",(rid,rec['day'])).fetchone(),'day_exists')
        version=save(db,rid,rec,key)
        result.append({'id':rid,'version':version})
    response=dict(ok=True,changed=result)
    db.execute('INSERT INTO requests(id,digest,result) VALUES(?,?,?)',(key,digest(req),pack(response)))
    return response


def operations(db,req):
    action=req['action']
    if action=='mutate':
        return mutate(db,req)
    if action=='voice_page':
        size=min(100,max(1,int(req.get('limit',100))))
        cursor=int(req.get('before',9223372036854775807))
        page=db.execute("""SELECT rowid,id,day,title,body,extra,updated_at,version,
                     (SELECT q.result FROM revisions v JOIN requests q ON v.operation=q.id
                      WHERE v.id=records.id AND v.version=records.version) AS receipt FROM records
              WHERE kind='voice' AND state='current' AND rowid<? ORDER BY rowid DESC LIMIT ?""",
              (cursor,size+1)).fetchall()
        rows=[]
        for r in page[:size]:
            extra=json.loads(r['extra'])
            receipt=json.loads(r['receipt'] or '{}')
            when=extra.get('时间') or extra.get('timestamp')
            if isinstance(when,str):
                when=int(datetime.fromisoformat(when).timestamp()*1000)
            rows.append(dict(id=extra.get('client_id',r['id']),ts=when,day=r['day'],
                        rid=r['id'],version=r['version'],type=r['title'],content=r['body'],
                        can_undo=bool(receipt.get('mobile') and receipt.get('operation')!='undo'),
                        raw=extra.get('原文',extra.get('raw',''))))
        return dict(ok=True,rows=rows,before=page[size-1]['rowid'] if len(page)>size else None)
    if action=='append_voice':
        when=req['ts']
        require(type(when)==int and 0<when<=4102444800000,'timestamp')
        day=datetime.fromtimestamp(when/1000,ZONE).date().isoformat()
        require(isinstance(req['raw'],str) and isinstance(req['content'],str)
                and req['content'].strip() and len(req['raw'])<=16000 and len(req['content'])<=16000,'content')
        return mutate(db,dict(request_id=req['request_id'],action='mutate',changes=[
                dict(op='add',kind='voice',section='小记',title='记录',body=req['content'],day=day,
                     extra=dict(timestamp=when,raw=req['raw'],client_id=req['request_id']))]))
    if action=='summary':
        counts=[dict(row) for row in db.execute('''SELECT kind,state,count(*) AS count FROM records
                  GROUP BY kind,state ORDER BY kind,state''')]
        return dict(ok=True,counts=counts,sequence=db.execute('SELECT max(seq) FROM revisions').fetchone()[0])
    if action=='get':
        row=db.execute('SELECT * FROM records WHERE id=?',(req['id'],)).fetchone()
        require(row,'missing_record')
        return dict(ok=True,id=row['id'],version=row['version'],record=record_data(row))
    if action=='history':
        rows=db.execute('SELECT version,created_at,snapshot FROM revisions WHERE id=? ORDER BY version DESC LIMIT 100',
                        (req['id'],))
        return dict(ok=True,history=[dict(version=r[0],at=r[1],record=json.loads(r[2])) for r in rows])
    if action=='changes':
        rows=db.execute('SELECT seq,id,version,created_at FROM revisions WHERE seq>? ORDER BY seq LIMIT 200',
                        (int(req['after']),))
        return dict(ok=True,changes=[dict(r) for r in rows])
    require(action in ('search','measurements'),'unknown_action')
    filters=['r.state=?']
    params=[req.get('state','current')]
    for k,col in [('kind','r.kind=?'),('start','r.day>=?'),('end','r.day<=?'),
                  ('section','instr(r.section,?)>0'),('title','instr(r.title,?)>0'),
                  ('q',"instr(lower(r.title||' '||r.section||' '||r.body),lower(?))>0")]:
        if req.get(k):
            filters.append(col)
            params.append(req[k])
    if action=='measurements':
        require(req.get('start') and req.get('end') and req.get('metric'),'range_required')
        filters.append('m.metric=?')
        params.append(req['metric'])
        select='''SELECT r.id,r.version,r.day,m.value_text,m.unit,m.qualifier FROM records r
                  JOIN measurements m ON m.id=r.id'''
    else:
        select='SELECT r.id,r.version,r.day,r.kind,r.title,r.section,r.body FROM records r'
    size=min(200,max(1,int(req.get('limit',20))))
    offset=max(0,int(req.get('offset',0)))
    rows=db.execute(select+' WHERE '+' AND '.join(filters)+
                    ' ORDER BY r.day DESC,r.updated_at DESC,r.rowid DESC LIMIT ? OFFSET ?',
                    [*params,size+1,offset]).fetchall()
    return dict(ok=True,rows=[dict(r) for r in rows[:size]],next_offset=offset+size if len(rows)>size else None)


def dispatch(db,req):
    if req['action'] in ('import','reconcile'):
        return ingest(db,req)
    if req['action']=='audit':
        return audit(db,req)
    return operations(db,req)


def main():
    os.umask(0o077)
    req=json.load(sys.stdin)
    write=req['action'] in ('import','reconcile','mutate')
    if req['action']=='import' and not DB.exists():
        db=sqlite3.connect(DB)
    else:
        db=sqlite3.connect(DB.as_uri()+('?mode=rw' if write else '?mode=ro'),uri=True)
    db.row_factory=sqlite3.Row
    try:
        db.execute('PRAGMA foreign_keys=ON')
        db.execute('PRAGMA temp_store=MEMORY')
        if req['action'] in ('import','reconcile'):
            require(db.execute('PRAGMA user_version').fetchone()[0] in (0,1),'schema')
            db.executescript(Path(__file__).with_name('schema.sql').read_text())
        db.execute('BEGIN IMMEDIATE' if write else 'BEGIN')
        response=dispatch(db,req)
        db.commit()
        print(pack(response))
    finally:
        db.close()


if __name__=='__main__':
    try:
        main()
    except Exception as exc:
        reason=str(exc) if type(exc)==ValueError and re.fullmatch('[a-z_]{1,36}',str(exc)) else type(exc).__name__
        print(pack({'ok':False,'error':reason,'line':__import__('traceback').extract_tb(exc.__traceback__)[-1].lineno}))
        sys.exit(1)
