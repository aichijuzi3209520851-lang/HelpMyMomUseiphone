#!/usr/bin/env bash
# 在本机工程根目录执行：bash server/deploy.sh
# 把中转服务部署到 ssh 别名 lcw 指向的阿里云 ECS。
# 注意：Windows 自带的 OpenSSH scp 不认 MSYS 路径（/d/...），这里统一转成 Windows 路径。
set -euo pipefail

SSH_ALIAS=lcw
DIR="$(cd "$(dirname "$0")" && pwd)"
if command -v cygpath >/dev/null 2>&1; then WDIR="$(cygpath -w "$DIR")"; else WDIR="$DIR"; fi

ssh "$SSH_ALIAS" 'rm -rf /tmp/assist-deploy && mkdir -p /tmp/assist-deploy'
# assist_relay/ 是实现包，必须和入口 relay.py 一起上传，否则线上会 ImportError
scp "$WDIR\requirements.lock.txt" "$WDIR\relay.py" "$WDIR\assist.conf" "$WDIR\assist-relay.service" "$WDIR\install_remote.sh" "$SSH_ALIAS:/tmp/assist-deploy/"
scp -r "$WDIR\assist_relay" "$SSH_ALIAS:/tmp/assist-deploy/"
ssh "$SSH_ALIAS" 'bash /tmp/assist-deploy/install_remote.sh'

# 拉回证书，供本机联调脚本使用（App 内固定的是公钥指纹 SPKI）
scp "$SSH_ALIAS:/tmp/assist-deploy/assist.crt" "$WDIR\assist.crt"
echo "证书已保存到 server/assist.crt"
python -c "import ssl,hashlib,sys; d=ssl.PEM_cert_to_DER_cert(open(sys.argv[1]).read()); print('CERT_SHA256='+hashlib.sha256(d).hexdigest())" "$DIR/assist.crt"
