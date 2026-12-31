"""SCGI adapter for the private Unix socket owned by nginx. No HTTP listener."""
import hashlib
import hmac
import json
from pathlib import Path
import re
import socket
import sqlite3
import sys

sys.path.insert(0, '/opt/xiaoji')
from memory import DB, dispatch, pack
from mirror import page
import phone_notes
import assistant

PHONE_ACTIONS = {'assistant_find','assistant_change','classify_note','append_voice','voice_page','owner_name','note_change','note_history'}
ACTIONS = PHONE_ACTIONS | {'sync_page','summary','get','search','history','measurements','mutate','changes'}
CLIENTS = Path('/var/lib/xiaoji/devices')


def authorized(header):
    match = re.fullmatch(rb'Bearer (desktop|phone|mirror)\.([a-f0-9]{64})',header)
    if not match:
        return False
    file = CLIENTS / (match[1].decode()+'.sha256')
    if not file.is_file():
        return False
    return hmac.compare_digest(file.read_text().strip(),hashlib.sha256(match[2]).hexdigest())


def owner_name(db):
    # Fixed projection. Never expose a caller-selected profile section, raw row or extra metadata.
    rows = db.execute("""SELECT extra FROM records WHERE kind='profile' AND state='current'
                         AND section='一、基本信息' AND title='姓名' LIMIT 2""").fetchall()
    name = None
    if len(rows) == 1:
        fields = json.loads(rows[0]['extra']).get('fields', {})
        value = fields.get('内容')
        if (fields.get('项目') == '姓名' and isinstance(value, str)
                and re.fullmatch(r'[一-鿿]{2,5}', value.strip())):
            name = value.strip()
    return {'ok': True, 'name': name}


def handle(file):
    digits=b''
    while len(digits)<6:
        ch=file.read(1)
        if ch==b':':
            break
        if not ch.isdigit():
            raise ValueError()
        digits+=ch
    length=int(digits)
    if not 0<length<=16384:
        raise ValueError()
    header=file.read(length)
    if file.read(1)!=b',' or not header.endswith(b'\0'):
        raise ValueError()
    fields=header[:-1].split(b'\0')
    pairs=dict(zip(fields[::2],fields[1::2],strict=True))
    if not authorized(pairs.get(b'HTTP_AUTHORIZATION',b'')):
        return '401 Unauthorized',{'ok':False}
    size=int(pairs[b'CONTENT_LENGTH'])
    if not 0<size<=262144:
        raise ValueError()
    req=json.loads(file.read(size))
    action=req['action']
    mirror = pairs[b'HTTP_AUTHORIZATION'].startswith(b'Bearer mirror.')
    if mirror != (action=='sync_page'):
        return '403 Forbidden',{'ok':False}
    if pairs[b'HTTP_AUTHORIZATION'].startswith(b'Bearer phone.') and action not in PHONE_ACTIONS:
        return '403 Forbidden',{'ok':False}
    if action not in ACTIONS:
        raise ValueError()
    write=action in ('assistant_change','classify_note','mutate','append_voice','note_change')
    db=sqlite3.connect(DB.as_uri()+('?mode=rw' if write else '?mode=ro'),uri=True,timeout=4)
    db.row_factory=sqlite3.Row
    try:
        db.execute('PRAGMA foreign_keys=ON')
        db.execute('PRAGMA temp_store=MEMORY')
        db.execute('BEGIN IMMEDIATE' if write else 'BEGIN')
        if action == 'owner_name':
            if set(req) != {'action'}:
                raise ValueError('unexpected_arguments')
            result = owner_name(db)
        elif action == 'assistant_find':
            result=assistant.find(db,req)
        elif action == 'assistant_change':
            result=assistant.change(db,req)
        elif action == 'classify_note':
            result=assistant.classify(db,req)
        elif action == 'voice_page':
            result=assistant.page_labels(db, dispatch(db,req))
        elif action == 'note_change':
            result=phone_notes.change(db,req)
        elif action == 'note_history':
            result=phone_notes.history(db,req)
        elif action == 'sync_page':
            result = page(db,req)
        else:
            result = dispatch(db,req)
        db.commit()
        return '200 OK',result
    finally:
        db.close()


def serve(conn):
    conn.settimeout(6)
    try:
        with conn.makefile('rb') as f:
            status,reply=handle(f)
        body=pack(reply).encode()
    except (ValueError,KeyError,IndexError,TypeError,OverflowError,sqlite3.IntegrityError) as exc:
        conflict=str(exc) in {'request_reuse','day_exists','version_conflict','repeated_id'}
        status='409 Conflict' if conflict else '400 Bad Request'
        body=b'{"ok":false,"error":"conflict"}' if conflict else b'{"ok":false,"error":"invalid_request"}'
    except Exception:
        status,body='503 Service Unavailable',b'{"ok":false}'
    head=f'Status: {status}\r\nCache-Control: no-store\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: {len(body)}\r\n\r\n'
    conn.sendall(head.encode()+body)


if __name__=='__main__':
    with socket.socket(fileno=3) as listener:
        while True:
            conn,_=listener.accept()
            with conn:
                try:
                    serve(conn)
                except OSError:
                    pass
