#!/usr/bin/env bash
# 在 ECS 上执行：安装中转服务、TLS 证书、nginx 443 配置与 systemd 单元。
# 幂等：重复执行只覆盖同名文件；证书与数据库已存在时保持不变（证书换了 App 里的固定指纹就失效）。
set -euo pipefail

SRC=/tmp/assist-deploy
IP=8.130.152.212

echo "== 1/6 nginx include 检查"
grep -nE 'include\s+/etc/nginx/conf\.d/\*\.conf' /etc/nginx/nginx.conf || {
  echo "nginx.conf 没有 include /etc/nginx/conf.d/*.conf，中止（不改动现有配置）"; exit 1;
}

echo "== 2/6 备份与独立 Python 环境"
STAMP=$(date +%Y%m%d-%H%M%S)
BACKUP="/opt/assist/backups/$STAMP"
sudo install -d -m 700 "$BACKUP"
for item in /opt/assist/relay.py /opt/assist/requirements.lock.txt /etc/nginx/conf.d/assist.conf /etc/systemd/system/assist-relay.service; do
  if sudo test -f "$item"; then sudo cp -p "$item" "$BACKUP/$(basename "$item")"; fi
done
if sudo test -f /opt/assist/assist.db; then
  sudo python3 -c 'import sqlite3,sys; src=sqlite3.connect(sys.argv[1]); dst=sqlite3.connect(sys.argv[2]); src.backup(dst); dst.close(); src.close()' /opt/assist/assist.db "$BACKUP/assist.db"
fi
sudo cp -p /etc/nginx/ssl/assist.crt "$BACKUP/assist.crt" 2>/dev/null || true
sudo cp -p /etc/nginx/ssl/assist.key "$BACKUP/assist.key" 2>/dev/null || true
# 仅使用本项目环境，不读写其他项目的 Python 环境。
sudo python3 -m venv /opt/assist/venv
sudo /opt/assist/venv/bin/python -m pip install -r "$SRC/requirements.lock.txt"
sudo install -d -m 755 /opt/assist
sudo chown admin:admin /opt/assist
sudo install -m 644 "$SRC/relay.py" /opt/assist/relay.py
sudo install -m 644 "$SRC/requirements.lock.txt" /opt/assist/requirements.lock.txt
/opt/assist/venv/bin/python -m py_compile /opt/assist/relay.py && echo "relay.py 语法 OK"

echo "== 3/6 TLS 证书（自签，SAN=IP:$IP，10 年；已存在则保持不变）"
sudo install -d /etc/nginx/ssl
sudo chmod 755 /etc/nginx/ssl
if ! sudo test -f /etc/nginx/ssl/assist.key; then
  tmp=$(mktemp -d)
  openssl req -x509 -newkey rsa:2048 -sha256 -days 3650 -nodes \
    -keyout "$tmp/assist.key" -out "$tmp/assist.crt" \
    -subj "/CN=assist-relay" \
    -addext "subjectAltName=IP:$IP" \
    -addext "basicConstraints=critical,CA:TRUE" \
    -addext "keyUsage=critical,digitalSignature,keyEncipherment,keyCertSign" \
    -addext "extendedKeyUsage=serverAuth" 2>/dev/null
  sudo install -m 600 "$tmp/assist.key" /etc/nginx/ssl/assist.key
  sudo install -m 644 "$tmp/assist.crt" /etc/nginx/ssl/assist.crt
  rm -rf "$tmp"
  echo "已生成新证书"
else
  echo "证书已存在，保持不变"
fi
sudo cp /etc/nginx/ssl/assist.crt "$SRC/assist.crt"
sudo chown admin:admin "$SRC/assist.crt"

echo "== 4/6 nginx 443 配置"
if [ -f /etc/nginx/conf.d/assist.conf ]; then
  sudo cp /etc/nginx/conf.d/assist.conf "/etc/nginx/conf.d/assist.conf.bak.$(date +%s)"
fi
sudo install -m 644 "$SRC/assist.conf" /etc/nginx/conf.d/assist.conf
sudo nginx -t
sudo systemctl reload nginx

echo "== 5/6 systemd"
sudo install -m 644 "$SRC/assist-relay.service" /etc/systemd/system/assist-relay.service
sudo systemctl daemon-reload
sudo systemctl enable assist-relay
# 必须 restart：enable --now 对已在运行的服务不会重新加载新的 relay.py
sudo systemctl restart assist-relay
sleep 1.5
systemctl is-active assist-relay || true

echo "== 6/6 自检"
curl -fsS http://127.0.0.1:9100/assist/health; echo
curl -fsSk https://127.0.0.1/assist-health; echo
echo "PIN_SHA256=$(openssl x509 -in /etc/nginx/ssl/assist.crt -noout -fingerprint -sha256 | sed 's/.*=//; s/://g' | tr 'A-F' 'a-f')"
echo "SPKI_SHA256=$(openssl x509 -in /etc/nginx/ssl/assist.crt -pubkey -noout | openssl pkey -pubin -outform der | openssl dgst -sha256 -hex | sed 's/.*=//')"
echo "80 端口原有服务："
curl -s -o /dev/null -m 5 -w "http://127.0.0.1/ -> %{http_code}\n" http://127.0.0.1/
curl -s -o /dev/null -m 5 -w "http://127.0.0.1:9000/ -> %{http_code}\n" http://127.0.0.1:9000/
