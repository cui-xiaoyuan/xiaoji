"""Only live record projections leave the store. The revision log stays on the server."""
import hashlib
import json
import sqlite3

def stamp(db,seq):
    if not seq: return ''
    row=db.execute('SELECT id,version,snapshot FROM revisions WHERE seq=?',(seq,)).fetchone()
    return hashlib.sha256(str(tuple(row)).encode()).hexdigest() if row else None

def page(db,req):
    if (set(req)!={'action','after','stamp'} or type(req['after']) is not int
            or not 0<=req['after']<=2**63-1 or not isinstance(req['stamp'],str)):
        raise ValueError('bad_cursor')
    after=req['after']
    if stamp(db,after)!=req['stamp']:
        return dict(ok=True,reset=True)
    # Collapse multiple edits of one row. Retracted and replaced records become tombstones.
    rows=db.execute("""SELECT v.seq,r.id,r.version,r.kind,r.day,r.section,r.title,r.body,r.extra,r.state
            FROM revisions v JOIN records r ON r.id=v.id AND r.version=v.version
            WHERE v.seq>? ORDER BY v.seq LIMIT 101""",(after,))
    changes=[]
    size=0
    more=False
    for row in rows:
        if len(changes)>=100 or size>=110000:
            more=True
            break
        after=row['seq']
        if row['state'] in ('current','reference'):
            item=dict(row)
            size+=len(row['extra'])+len(row['body'])
            item['extra']=json.loads(row['extra'])
        else:
            item=dict(id=row['id'],seq=after,removed=True)
        changes.append(item)
    count=db.execute("SELECT count(*) FROM records WHERE state IN ('current','reference')").fetchone()[0]
    return dict(ok=True,after=after,stamp=stamp(db,after),changes=changes,more=more,count=count)
