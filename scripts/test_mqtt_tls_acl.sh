#!/usr/bin/env bash
set -euo pipefail
TMP=$(mktemp -d)
BROKER_DIR="/etc/mosquitto/community-ci-${GITHUB_RUN_ID:-local}"
BROKER_PID=""
SUB_PID=""
cleanup() {
  if [[ -n "$SUB_PID" ]]; then kill "$SUB_PID" 2>/dev/null || :; fi
  if [[ -n "$BROKER_PID" ]]; then sudo kill "$BROKER_PID" 2>/dev/null || :; fi
  sudo rm -rf "$BROKER_DIR"
  rm -rf "$TMP"
}
trap cleanup EXIT
cd "$TMP"
openssl req -x509 -newkey rsa:2048 -sha256 -nodes -keyout server.key -out server.crt -days 1 -subj '/CN=localhost' -addext 'subjectAltName=DNS:localhost,IP:127.0.0.1' >/dev/null 2>&1
mosquitto_passwd -b -c passwords resident_a 'Only-For-Local-Test-A'
mosquitto_passwd -b passwords resident_b 'Only-For-Local-Test-B'
mosquitto_passwd -b passwords foreign 'Only-For-Local-Test-C'
cat >acl <<'ACL'
user resident_a
topic write comunidades/comunidad01/alertas/resident_a
topic read comunidades/comunidad01/alertas/+
user resident_b
topic write comunidades/comunidad01/alertas/resident_b
topic read comunidades/comunidad01/alertas/+
user foreign
topic write comunidades/otra/alertas/foreign
topic read comunidades/otra/alertas/+
ACL
# Ubuntu's Mosquitto AppArmor profile restricts config/cert paths to /etc/mosquitto.
sudo mkdir -p "$BROKER_DIR"
sudo cp passwords acl server.crt server.key "$BROKER_DIR/"
sudo chown -R mosquitto:mosquitto "$BROKER_DIR"
sudo chmod 750 "$BROKER_DIR"
cat >mosquitto.conf <<CONF
user mosquitto
listener 18883 127.0.0.1
allow_anonymous false
password_file $BROKER_DIR/passwords
acl_file $BROKER_DIR/acl
certfile $BROKER_DIR/server.crt
keyfile $BROKER_DIR/server.key
persistence false
log_dest stdout
CONF
sudo cp mosquitto.conf "$BROKER_DIR/mosquitto.conf"
sudo chmod 644 "$BROKER_DIR/mosquitto.conf"
sudo mosquitto -c "$BROKER_DIR/mosquitto.conf" -v &
BROKER_PID=$!
sleep 2
sudo kill -0 "$BROKER_PID" || { echo 'Broker did not start' >&2; exit 1; }
A=(-h localhost -p 18883 --cafile server.crt -u resident_a -P Only-For-Local-Test-A)
B=(-h localhost -p 18883 --cafile server.crt -u resident_b -P Only-For-Local-Test-B)
C=(-h localhost -p 18883 --cafile server.crt -u foreign -P Only-For-Local-Test-C)
SUB_TOPIC='comunidades/comunidad01/alertas/+'
PUB_TOPIC='comunidades/comunidad01/alertas/resident_a'
mosquitto_sub ${B[@]} -t "$SUB_TOPIC" -q 1 -C 1 -W 6 > received.txt &
SUB_PID=$!
sleep 1
mosquitto_pub ${A[@]} -t "$PUB_TOPIC" -q 1 -m '{"id":"alert-e2e-001","communityId":"comunidad01","uid":"resident_a","name":"A","home":"311A","state":"active"}'
wait "$SUB_PID"
SUB_PID=""
grep -q '"id":"alert-e2e-001"' received.txt
echo 'PASS T01: two authenticated clients exchange a QoS1 alert over TLS'
mosquitto_sub ${C[@]} -t "$SUB_TOPIC" -q 1 -C 1 -W 3 > foreign.txt 2>foreign.err &
SUB_PID=$!
sleep 1
mosquitto_pub ${A[@]} -t "$PUB_TOPIC" -q 1 -m '{"id":"alert-e2e-002"}'
wait "$SUB_PID" || :
SUB_PID=""
test ! -s foreign.txt
echo 'PASS T02: foreign community cannot receive events'
mosquitto_sub ${B[@]} -t "$SUB_TOPIC" -q 1 -C 1 -W 3 > forged.txt &
SUB_PID=$!
sleep 1
mosquitto_pub ${A[@]} -t comunidades/comunidad01/alertas/resident_b -q 1 -m '{"id":"forged","uid":"resident_b"}' || :
wait "$SUB_PID" || :
SUB_PID=""
test ! -s forged.txt
echo 'PASS T03: broker denies writes to another resident UID'
mosquitto_pub ${A[@]} -t "$PUB_TOPIC" -q 1 -m '{"id":"old-event"}'
mosquitto_sub ${B[@]} -t "$SUB_TOPIC" -q 1 -C 1 -W 2 > retained.txt || :
test ! -s retained.txt
echo 'PASS T04: non-retained alert is not replayed'
if mosquitto_pub -h localhost -p 18883 --cafile server.crt -u resident_a -P wrong -t "$PUB_TOPIC" -q 1 -m '{}' >/dev/null 2>&1; then
  echo 'FAIL T05: bad credentials accepted' >&2; exit 1
fi
echo 'PASS T05: bad credentials rejected'
if mosquitto_pub -h localhost -p 18883 -u resident_a -P Only-For-Local-Test-A -t "$PUB_TOPIC" -m '{}' >/dev/null 2>&1; then
  echo 'FAIL T06: plaintext accepted' >&2; exit 1
fi
echo 'PASS T06: TLS-only listener rejects plaintext'
echo 'MQTT_TLS_ACL_RESULT=6/6 (synthetic clients, not Android devices)'
