"""Read a bounded Feishu snapshot into RAM. Never write personal content to disk."""
import concurrent.futures as futures
import hashlib
import json
from pathlib import Path
import os
import subprocess
import sys

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(Path(os.environ["XJ_IMPORT_ADAPTER"])))
import refresh_index as idx
from records_index import ROOTS, validate, INDEX, root_doc, kind_of


def pack(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(',', ':'))


def digest(value):
    return hashlib.sha256(pack(value).encode()).hexdigest()


def fetch_doc(meta):
    doc = idx.api('docs', '+fetch', '--doc', meta['obj_token'], '--scope', 'full',
                  '--detail', 'with-ids')['document']
    if doc['document_id'] != meta['obj_token'] or doc['revision_id'] < meta.get('revision_id', 0):
        raise ValueError('unexpected version')
    idx.extract(doc['content'], meta['title'])
    return dict(source='doc:'+meta['obj_token'], revision=doc['revision_id'], kind=meta['kind'],
                body=dict(title=meta['title'], parent=meta['parent_node_token'], content=doc['content']))


def fetch_base():
    token, table = os.environ["FEISHU_BASE_TOKEN"], os.environ["FEISHU_TABLE_ID"]
    args = ['--base-token', token, '--table-id', table]
    fields = idx.api('base', '+field-list', *args)['fields']
    schema = {f['name']: f['type'] for f in fields}
    if not {'时间','内容','类型','原文'} <= schema.keys():
        raise ValueError('unknown schema')
    offset, revision, rows = 0, None, {}
    while True:
        page = idx.api('base', '+record-list', *args, '--format', 'json', '--limit', '200',
                       '--offset', str(offset))
        if revision is None:
            revision = page['rev']
        if revision != page['rev'] or set(page['fields']) != schema.keys():
            raise ValueError('base changed')
        for rid, row in zip(page['record_id_list'],page['data'], strict=True):
            if not rid or rid in rows:
                raise ValueError('duplicate record')
            rows[rid] = dict(zip(page['fields'],row,strict=True))
        if not page['has_more']:
            break
        new_offset = page.get('next_offset', offset + len(page['data']))
        if new_offset <= offset:
            raise ValueError('no progress')
        offset = new_offset
    return dict(source='base:'+token+':'+table, revision=revision, kind='voice',
                body=dict(schema=schema, rows=rows, timezone=page.get('timezone')))


def snapshot():
    docs = validate(json.loads(INDEX.read_text()))
    known = {d['obj_token']:d for d in docs}
    latest = idx.discover()
    if not set(known) <= {m['obj_token'] for m in latest}:
        raise ValueError('missing indexed docs')
    parents = {root_doc(latest, k)['node_token']:k for k in ROOTS}
    for m in latest:
        m['kind'] = parents.get(m['parent_node_token']) or kind_of(m['title'])
        if m['obj_type'] != 'docx' or not m['kind']:
            raise ValueError('unknown doc')
        m['revision_id'] = known.get(m['obj_token'],{}).get('revision_id',0)
    with futures.ThreadPoolExecutor(max_workers=3) as pool:
        result = list(pool.map(fetch_doc,latest))
    result.append(fetch_base())
    return sorted(result,key=lambda x:x['source'])


def main():
    if len(sys.argv) != 2 or sys.argv[1] not in ('import','audit','reconcile'):
        raise SystemExit('use import, reconcile or audit')
    sources = snapshot()
    checks = {s['source']:[s['revision'],digest(s['body'])] for s in sources}
    expected = digest(checks)
    request = dict(action=sys.argv[1],manifest=expected,checks=checks)
    if sys.argv[1] in ('import','reconcile'):
        request['sources']=sources
    out = subprocess.run([str(ROOT/'memory/remote.sh')],input=pack(request).encode(),
                         capture_output=True,timeout=120)
    if out.returncode:
        print(out.stdout.decode()[:240] if out.stdout else 'SSH failed',file=sys.stderr)
        raise SystemExit(1)
    report=json.loads(out.stdout)
    if report.get('manifest')!=expected or not report.get('ok'):
        raise ValueError('manifest mismatch')
    print(pack(report))


if __name__ == '__main__':
    try:
        main()
    except Exception as exc:
        raise SystemExit('Transfer stopped: '+type(exc).__name__) from None
