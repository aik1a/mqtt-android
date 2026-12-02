#!/usr/bin/env node
// Local-only TLS MQTT lab. Requires Docker Desktop and Node 20+.
// All generated keys, passwords and certificates stay in .local-mqtt/ (gitignored).
import { randomBytes } from 'node:crypto';
import { spawnSync } from 'node:child_process';
import { existsSync, mkdirSync, readFileSync, writeFileSync, chmodSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const dir = join(root, '.local-mqtt');
const config = join(dir, 'config');
const credentialsFile = join(dir, 'credentials.json');
const container = 'comunidad-mqtt-local';

function execute(binary, args, quiet=false) {
  const result = spawnSync(binary,args,{encoding:'utf8',stdio:quiet?'pipe':'inherit'});
  if(result.error) throw new Error(binary+': '+result.error.message);
  if(result.status !== 0) throw new Error(binary+' failed (exit '+result.status+')'+(quiet?': '+(result.stderr||'').trim():''));
  return quiet ? (result.stdout||'').trim() : '';
}
const docker = (args,quiet=false) => execute('docker',args,quiet);

function ensureDocker() { docker(['info'],true); }
function present() {
  try { return docker(['inspect','-f','{{.State.Running}}',container],true)==='true'; }
  catch { return false; }
}
function generateCertificates() {
  // A short-lived CA; private key never leaves local disk or gets committed.
  const script = [
    'set -eu',
    'apk add --no-cache openssl >/dev/null',
    'cd /work',
    "openssl req -x509 -newkey rsa:2048 -nodes -sha256 -days 30 -keyout ca.key -out ca.crt -subj '/CN=CC-MQTT-Local-CA' >/dev/null 2>&1",
    "openssl req -new -newkey rsa:2048 -nodes -keyout server.key -out server.csr -subj '/CN=10.0.2.2' >/dev/null 2>&1",
    "printf 'subjectAltName=IP:10.0.2.2,IP:127.0.0.1,DNS:localhost\\nextendedKeyUsage=serverAuth\\n' > tls.ext",
    'openssl x509 -req -in server.csr -CA ca.crt -CAkey ca.key -CAcreateserial -days 30 -sha256 -extfile tls.ext -out server.crt >/dev/null 2>&1',
    'chmod 644 server.key server.crt ca.crt'
  ].join('\n');
  docker(['run','--rm','-v',config+':/work','alpine:3.20','sh','-ec',script]);
}
function updateCredentials(uid) {
  if (!/^[A-Za-z0-9_-]{1,128}$/.test(uid)) throw new Error('Invalid Firebase UID');
  let store={};
  if(existsSync(credentialsFile)) store=JSON.parse(readFileSync(credentialsFile,'utf8'));
  if(store[uid]) return;
  const password=randomBytes(21).toString('base64url');
  const passFile=join(config,'passwords');
  const args=['run','--rm','-v',config+':/mosquitto/config','eclipse-mosquitto:2',
    'mosquitto_passwd','-b'];
  if(!existsSync(passFile)) args.push('-c');
  docker([...args,'/mosquitto/config/passwords',uid,password]);
  // Demo only: allow broker's non-root process to read the password database.
  try { chmodSync(passFile,0o644); } catch { /* Windows mount permissions */ }
  store[uid]={username:uid,password};
  writeFileSync(credentialsFile,JSON.stringify(store,null,2)+'\n',{mode:0o600});
}
function prepare() {
  mkdirSync(config,{recursive:true});
  if(!existsSync(join(config,'ca.crt'))||!existsSync(join(config,'server.crt'))) generateCertificates();
  writeFileSync(join(config,'mosquitto.conf'),[
    'listener 8883 0.0.0.0',
    'allow_anonymous false',
    'password_file /mosquitto/config/passwords',
    'acl_file /mosquitto/config/acl',
    'certfile /mosquitto/config/server.crt',
    'keyfile /mosquitto/config/server.key',
    'persistence false',
    'log_dest stdout',
    ''
  ].join('\n'));
  // Only locally provisioned demo users can authenticate. Their broker
  // usernames match their Firebase UIDs, preventing topic spoofing.
  writeFileSync(join(config,'acl'),[
    'pattern write comunidades/comunidad01/alertas/%u',
    'pattern read comunidades/comunidad01/alertas/+',
    ''
  ].join('\n'));
  updateCredentials('demo-neighbor');
  updateCredentials('demo-admin');
  // The password CLI may create a root-owned 0600 file inside Docker.
  // Apply permissions from another root container; the host user may not own it.
  docker(['run','--rm','-v',config+':/work','alpine:3.20','sh','-ec',
    'chmod 644 /work/passwords /work/acl /work/server.crt /work/server.key /work/mosquitto.conf']);
}
const command=process.argv[2]||'start';
try {
  if(!['start','stop','status','add-user'].includes(command))
    throw new Error('Usage: node scripts/local-mqtt.mjs start|stop|status|add-user FIREBASE_UID');
  ensureDocker();
  if(command==='stop') {
    if(present()) docker(['rm','-f',container]);
    console.log('Local MQTT broker stopped'); process.exit(0);
  }
  if(command==='status') {
    if(!present()) throw new Error('Broker is not running; see docker logs '+container);
    console.log('Local TLS broker running on 127.0.0.1:8883');
    process.exit(0);
  }
  prepare();
  if(command==='add-user') {
    const uid=process.argv[3];
    updateCredentials(uid);
    docker(['run','--rm','-v',config+':/work','alpine:3.20','sh','-ec','chmod 644 /work/passwords']);
    if(present()) docker(['restart',container]);
    console.log('Created local MQTT identity for UID '+uid+'. Read credentials from '+credentialsFile);
    process.exit(0);
  }
  if(!present()) {
    try { docker(['rm','-f',container],true); } catch { /* no existing container */ }
    docker(['run','-d','--name',container,'-p','127.0.0.1:8883:8883',
      '-v',config+':/mosquitto/config:ro','eclipse-mosquitto:2',
      'mosquitto','-c','/mosquitto/config/mosquitto.conf']);
  }
  await new Promise(resolve=>setTimeout(resolve,1200));
  if(!present()) {
    const logs=docker(['logs',container],true);
    throw new Error('Broker terminated after startup. Container logs: '+logs.slice(-3000));
  }
  console.log('Broker URL in Android emulators: ssl://10.0.2.2:8883');
  console.log('Android test CA certificate: '+join(config,'ca.crt'));
  console.log('Local identities and passwords: '+credentialsFile);
  console.log('Import the CA into each emulator (Settings > Security > Install a CA certificate).');
  console.log('No Firebase production credentials are used or modified.');
} catch(e) {
  console.error('LOCAL_MQTT_ERROR: '+e.message);
  process.exitCode=1;
}
