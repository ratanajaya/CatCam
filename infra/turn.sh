#!/bin/bash
set -euo pipefail
umask 077
export DEBIAN_FRONTEND=noninteractive
# Never start the package with its default configuration.
systemctl stop coturn.service || true
systemctl mask coturn.service
apt-get update -q
apt-get install -y --no-install-recommends coturn python3 ca-certificates
python3 - <<'PY'
import base64, json, os, re, time, urllib.request

def metadata(path):
    url = 'http://metadata.google.internal/computeMetadata/v1/' + path
    req = urllib.request.Request(url, headers={'Metadata-Flavor': 'Google'})
    with urllib.request.urlopen(req, timeout=5) as response:
        return response.read().decode()

project = metadata('project/project-id')
private = metadata('instance/network-interfaces/0/ip')
public = metadata('instance/network-interfaces/0/access-configs/0/external-ip')
url = f'https://secretmanager.googleapis.com/v1/projects/{project}/secrets/catcam-turn/versions/__VERSION__:access'
for attempt in range(12):
    try:
        token = json.loads(metadata('instance/service-accounts/default/token'))['access_token']
        req = urllib.request.Request(url, headers={'Authorization': 'Bearer ' + token})
        with urllib.request.urlopen(req, timeout=10) as response:
            secret = base64.b64decode(json.load(response)['payload']['data']).decode('ascii')
        break
    except OSError:
        if attempt == 11:
            raise
        time.sleep(5)
if not re.fullmatch('[0-9a-f]{64}', secret):
    raise SystemExit('Invalid TURN secret format')

config = f"""listening-ip={private}
relay-ip={private}
external-ip={public}/{private}
listening-port=3478
min-port=49160
max-port=49200
realm=catcam
fingerprint
use-auth-secret
static-auth-secret={secret}
no-cli
no-tls
no-dtls
no-tcp-relay
no-multicast-peers
no-software-attribute
stale-nonce=600
user-quota=4
total-quota=16
max-bps=1000000
bps-capacity=16000000
no-stdout-log
simple-log
log-file=/dev/null
denied-peer-ip=0.0.0.0-0.255.255.255
denied-peer-ip=10.0.0.0-10.255.255.255
denied-peer-ip=100.64.0.0-100.127.255.255
denied-peer-ip=127.0.0.0-127.255.255.255
denied-peer-ip=169.254.0.0-169.254.255.255
denied-peer-ip=172.16.0.0-172.31.255.255
denied-peer-ip=192.168.0.0-192.168.255.255
denied-peer-ip=224.0.0.0-255.255.255.255
"""
with open('/etc/turnserver.conf.new', 'w') as out:
    out.write(config)
os.replace('/etc/turnserver.conf.new', '/etc/turnserver.conf')
PY
chown root:turnserver /etc/turnserver.conf
chmod 0640 /etc/turnserver.conf
systemctl unmask coturn.service
systemctl enable --now coturn.service
systemctl is-active --quiet coturn.service
