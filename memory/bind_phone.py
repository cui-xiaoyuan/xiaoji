"""Enroll one approved, USB-connected debug build without starting the application."""
import os
import client
import re
import shlex
import subprocess
import sys

PKG='com.incxy.xiaoji.community'


def adb(*args,data=None):
    return subprocess.run(['adb','-d',*args],input=data,capture_output=True,check=True,timeout=30).stdout


def main():
    control=os.environ['XJ_CONTROL']
    if sys.argv[1:] not in ([], ['--mirror']):
        raise SystemExit('Expected no arguments or --mirror.')
    role='mirror' if sys.argv[1:] else 'phone'
    if adb('get-serialno').strip()!=os.environ['XJ_SERIAL'].encode():
        raise SystemExit('Unexpected USB device. Check the intended phone.')
    info=adb('shell','dumpsys','package',PKG)
    if b'DEBUGGABLE' not in info:
        raise SystemExit('Install the memory build before binding.')
    # Do not import a legacy upload queue twice. Stop for reconciliation instead.
    if adb('shell','run-as',PKG,'ls','files').splitlines().count(b'feishu_outbox.jsonl'):
        raise SystemExit('Check pending legacy records before binding.')
    name='memory-mirror' if role=='mirror' else 'memory-device'
    path='no_backup/'+name
    adb('shell','run-as',PKG,'mkdir','-p','no_backup')
    if client.HOST == 'memory.example.com' or not re.fullmatch(r'[a-zA-Z0-9.-]+',client.HOST):
        raise ValueError('Configure your server in client.py first.')
    present=adb('shell','run-as',PKG,'ls','no_backup').splitlines()
    if b'memory-host' in present:
        if adb('shell','run-as',PKG,'cat','no_backup/memory-host').strip()!=client.HOST.encode():
            raise ValueError('Existing host mismatch')
    elif b'memory-device' in present:
        raise ValueError('Existing credential without host')
    else:
        adb('shell','-T','run-as',PKG,'sh','-c',shlex.quote('umask 077; cat > no_backup/memory-host'),data=client.HOST.encode())
    if role=='mirror' and b'memory-device' not in present:
        raise SystemExit('Bind voice storage first.')
    if name.encode() not in present:
        # Generate on the phone. Only the SHA-256 digest leaves the app sandbox.
        create = ("set -eu; umask 077; head -c 32 /dev/urandom | od -An -v -tx1 "
                  "| tr -d '[:space:]' > no_backup/memory-device.tmp; "
                  "grep -Eq '^[0-9a-f]{64}$' no_backup/memory-device.tmp")
        adb('shell','-T','run-as',PKG,'sh','-c',shlex.quote(create.replace("memory-device",name)))
        adb('shell','run-as',PKG,'mv',path+'.tmp',path)
    if adb('shell','run-as',PKG,'wc','-c',path).split()[0] != b'64':
        raise SystemExit('Unexpected credential size.')
    digest=adb('shell','run-as',PKG,'sha256sum',path).split()[0]
    if not re.fullmatch(b'[a-f0-9]{64}',digest):
        raise SystemExit('Unexpected credential fingerprint.')
    subprocess.run(['ssh','-T','-S',control,'-o','BatchMode=yes','-o','StrictHostKeyChecking=yes',
                    'root@memory.example.com',
                    ('set -eu; cd /var/lib/xiaoji/devices; umask 077; exec 9>.phone.lock; flock -x 9; '
                    'if test -e phone.sha256; then cmp -s - phone.sha256; else '
                    'cat > .phone.next; chgrp xiaoji .phone.next; chmod 640 .phone.next; '
                    'mv .phone.next phone.sha256; fi').replace('phone',role)],input=digest,check=True)
    print('Bound. No activity or microphone service started.')


if __name__=='__main__':
    try:
        main()
    except Exception as exc:
        sys.exit('Provisioning stopped: '+type(exc).__name__)
