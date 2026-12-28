"""Root-only scheduled snapshot. Drop privileges before opening user-owned SQLite files."""
import datetime
import hashlib
import json
import os
from pathlib import Path
import pwd
import sqlite3
import subprocess
import tempfile

os.umask(0o077)
vault = Path('/var/backups/xiaoji')
secret = Path('/etc/xiaoji/backup.key')
user = pwd.getpwnam('xiaoji')
gpg = ['/usr/bin/gpg','--batch','--quiet','--pinentry-mode','loopback',
       '--passphrase-file',str(secret),'--no-symkey-cache']
stamp = datetime.datetime.now(datetime.timezone.utc).strftime('%Y%m%dT%H%M%SZ')
target = vault / ('memory-'+stamp+'.sqlite3.gpg')
with tempfile.TemporaryDirectory(dir=vault) as d:
    tmp=Path(d)
    keyring=tmp/'gnupg'
    keyring.mkdir(mode=0o700)
    gpg.extend(['--homedir',str(keyring)])
    snapshot=tmp/'snapshot'
    # SQLite snapshot stays in the private server backup directory.
    db=sqlite3.connect(snapshot)
    db.execute("PRAGMA journal_mode=MEMORY")
    db.execute("PRAGMA temp_store=MEMORY")
    try:
        os.seteuid(user.pw_uid)
        src=sqlite3.connect('file:/var/lib/xiaoji/memory.sqlite3?mode=ro',uri=True)
        src.backup(db,pages=256)
        src.close()
        if db.execute('PRAGMA integrity_check').fetchone()[0]!='ok' or db.execute('PRAGMA foreign_key_check').fetchone():
            raise RuntimeError('inconsistent snapshot')
        counts=[db.execute('SELECT count(*) FROM '+table).fetchone()[0] for table in ('archives','records','revisions')]
        if min(counts)<1:
            raise RuntimeError('no data')
    finally:
        os.seteuid(0)
        db.close()
    encrypted=tmp/'encrypted'
    subprocess.run(gpg+['--cipher-algo','AES256','--output',str(encrypted),'--symmetric',str(snapshot)],check=True)
    proc=subprocess.Popen(gpg+['--decrypt',str(encrypted)],stdout=subprocess.PIPE)
    digest=hashlib.file_digest(proc.stdout,'sha256').digest()
    with snapshot.open('rb') as file:
        if proc.wait()!=0 or digest!=hashlib.file_digest(file,'sha256').digest():
            raise RuntimeError('backup verification failed')
    os.replace(encrypted,target)
    print(json.dumps(dict(success=True,archives=counts[0],records=counts[1],revisions=counts[2])))
# Keep the latest 30 and one per month for one year. Only manage this task's snapshots.
months=set()
for i,item in enumerate(sorted(vault.glob('memory-????????T??????Z.sqlite3.gpg'),reverse=True)):
    month=item.name[7:13]
    keep=month not in months and len(months)<12
    months.add(month)
    if i>=30 and not keep:
        item.unlink()
