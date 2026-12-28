#!/bin/bash
# SSH transports one JSON request on stdin. No passwords in this project.
set -eu
opts=(-T -o BatchMode=yes -o StrictHostKeyChecking=yes -o UpdateHostKeys=no -o ConnectTimeout=10)
if [[ -n "${XJ_CONTROL:-}" ]]; then opts+=(-S "$XJ_CONTROL"); fi
exec ssh "${opts[@]}" "${XJ_HOST:-root@memory.example.com}" 'cd /var/lib/xiaoji && umask 077 && exec /usr/sbin/runuser -u xiaoji -- /www/server/python_manager/versions/3.12.0/bin/python3 -I -B /opt/xiaoji/memory.py'
