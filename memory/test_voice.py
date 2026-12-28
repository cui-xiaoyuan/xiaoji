"""Exercise the phone protocol using synthetic rows and an isolated in-memory database."""
import sqlite3
import uuid
from pathlib import Path
from memory import dispatch


def test_append_and_retry():
    db = sqlite3.connect(':memory:')
    db.row_factory = sqlite3.Row
    db.executescript(Path(__file__).with_name('schema.sql').read_text())
    req = dict(action='append_voice',request_id=str(uuid.uuid4()),ts=1797379200000,
               content='测试物品在蓝色盒子里。',raw='测试物品在蓝色盒子里')
    with db:
        result = dispatch(db,req)
    assert result['ok'] and len(result['changed']) == 1
    with db:
        assert dispatch(db,req) == result
    try:
        with db:
            dispatch(db,dict(req,content='不同内容'))
    except ValueError as exc:
        assert str(exc) == 'request_reuse'
    else:
        raise AssertionError('Conflicting reuse accepted')
    with db:
        dispatch(db,dict(req,request_id=str(uuid.uuid4())))
    page = dispatch(db,dict(action='voice_page',limit=1))
    assert page['before'] and len(page['rows']) == 1
    page2 = dispatch(db,dict(action='voice_page',limit=1,before=page['before']))
    assert page2['before'] is None and len(page2['rows']) == 1
    assert page['rows'][0]['id'] != page2['rows'][0]['id']
    assert page2['rows'][0]['id'] == req['request_id']
    assert all(page2['rows'][0][name] == req[name] for name in ['raw','content','ts'])
    db.close()


if __name__ == '__main__':
    test_append_and_retry()
    print('Isolated append, replay, conflict and paged read passed.')
