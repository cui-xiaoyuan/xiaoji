import os
"""Read-only comparison of phone and desktop voice pages. No activity, service, or record writes."""
import json
import shlex
import sys
from bind_phone import PKG, adb
import client


def phone(request):
    import re
    if not re.fullmatch(r"[a-zA-Z0-9.-]+",client.HOST) or client.HOST=="memory.example.com": raise ValueError("Configure memory host")
    # Send the credential via an on-device pipe. No plaintext token in process arguments.
    cmd = """set -eu
    { printf 'Authorization: Bearer phone.'; cat no_backup/memory-device; printf '\\n'; } |
    /system/bin/curl -q -sS --max-time 15 --capath /system/etc/security/cacerts \
        -H @- -H 'Content-Type: application/json' -w '\\n%{http_code}' \
        https://""" + client.HOST + """/v1/memory --data-binary """ + shlex.quote(json.dumps(request))
    response = adb('shell','-T','run-as',PKG,'sh','-c',shlex.quote(cmd))
    body, code = response.rsplit(b'\n',1)
    return int(code), json.loads(body)


def main():
    if adb('get-serialno').strip()!=os.environ['XJ_SERIAL'].encode():
        raise SystemExit('Unexpected phone.')
    status, _ = phone(dict(action='summary'))
    if status != 403:
        raise SystemExit(f'Unexpected scope check result: HTTP {status}')
    print('Phone denied desktop summary: HTTP 403')
    count = 0
    request = dict(action='voice_page', limit=100)
    while True:
        code, page = phone(request)
        if code != 200 or not page.get('ok'):
            raise SystemExit(f'Phone read failed: HTTP {code}')
        if page != client.call(request):
            raise SystemExit('Voice pages differ. Check for concurrent changes.')
        count += len(page['rows'])
        if page['before'] is None:
            break
        if not 0 < page['before'] < request.get('before', 2**63):
            raise SystemExit('Invalid page cursor.')
        request['before'] = page['before']
    print(f'Phone HTTPS read verified: HTTP 200, {count} matching records.')


if __name__ == '__main__':
    try:
        main()
    except Exception as exc:
        sys.exit('Verification stopped: ' + type(exc).__name__)
