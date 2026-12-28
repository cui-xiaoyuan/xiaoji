"""Desktop client: read a single request from stdin. Never put private values in argv."""
import hashlib
import http.client
import json
import os
import secrets
import subprocess
import sys

HOST = 'memory.example.com'
SERVICE = 'com.example.xiaoji.desktop.v1'
KEY = ['/usr/bin/security','find-generic-password','-a','desktop','-s',SERVICE]


def desktop_key():
    r=subprocess.run(KEY+['-w'],capture_output=True,timeout=20)
    if r.returncode != 0:
        raise RuntimeError('Keychain unavailable')
    key=r.stdout.strip()
    if len(key)!=64:
        raise ValueError('unexpected key')
    return key


def enroll():
    check=subprocess.run(KEY,capture_output=True)
    if check.returncode==44:
        secret=secrets.token_hex(32)
        cmd=f'add-generic-password -a desktop -s {SERVICE} -w {secret}\n'
        subprocess.run(['/usr/bin/security','-i'],input=cmd.encode(),capture_output=True,check=True)
    value=hashlib.sha256(desktop_key()).hexdigest()
    subprocess.run(['ssh','-T','-S',os.environ['XJ_CONTROL'],'-o','BatchMode=yes',
                    '-o','StrictHostKeyChecking=yes','root@memory.example.com',
                    'cd /var/lib/xiaoji/devices && umask 077 && set -e; '
                    'test "$PWD" = /var/lib/xiaoji/devices || exit 1; '
                    'if test -e desktop.sha256; then cmp -s - desktop.sha256; else '
                    'cat > desktop.sha256 && chgrp xiaoji desktop.sha256 && chmod 640 desktop.sha256; fi'],
                   input=value.encode(),check=True)


def call(data):
    conn=http.client.HTTPSConnection(HOST,timeout=20)
    try:
        conn.request('POST','/v1/memory',json.dumps(data,ensure_ascii=False,allow_nan=False).encode(),
                     {'Content-Type':'application/json','Authorization':b'Bearer desktop.'+desktop_key()})
        res=conn.getresponse()
        if res.status!=200:
            raise SystemExit(f'HTTP {res.status}')
        return json.loads(res.read())
    finally:
        conn.close()


if __name__=='__main__':
    try:
        if sys.argv[1:]==['enroll']:
            enroll()
        elif len(sys.argv)==1:
            print(json.dumps(call(json.load(sys.stdin)),ensure_ascii=False))
        else:
            raise SystemExit('submit JSON on stdin')
    except Exception as exc:
        raise SystemExit('Request stopped: '+type(exc).__name__) from None
