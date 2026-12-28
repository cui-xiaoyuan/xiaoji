#!/bin/bash
set -eu
cd /www/server/panel
dir=vhost/letsencrypt/memory.example.com
if ! openssl x509 -checkend 2592000 -noout -in "$dir/fullchain.pem" >/dev/null; then
    PYTHONPATH=/www/server/panel:/www/server/panel/class pyenv/bin/python3 class/acme_v2.py --domain=memory.example.com --type=http --path=/srv/xiaoji-challenge > /etc/xiaoji/issue.log 2>&1
    chmod 600 "$dir/privkey.pem" "$dir/fullchain.pfx"
    openssl x509 -checkend 2592000 -noout -in "$dir/fullchain.pem" >/dev/null
fi
if [ "$dir/fullchain.pem" -nt /etc/xiaoji/loaded ]; then
    /usr/bin/nginx -t
    /usr/bin/nginx -s reload
    touch /etc/xiaoji/loaded
fi
