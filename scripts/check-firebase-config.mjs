#!/usr/bin/env node
// Non-secret local check. This deliberately prints neither API keys nor tokens.
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
const root = resolve(dirname(fileURLToPath(import.meta.url)),'..');
const file = join(root,'app','google-services.json');
const expectedProject = 'mqtt-45087';
const expectedPackage = 'cl.aik1a.comunidadconectada';
if(!existsSync(file)){
  console.error('FIREBASE_CONFIG=MISSING: download google-services.json for '+expectedProject+' and save to app/');
  process.exit(2);
}
try {
  const cfg=JSON.parse(readFileSync(file,'utf8'));
  const project=cfg.project_info?.project_id;
  const url=cfg.project_info?.firebase_url;
  const match=cfg.client?.some(c=>c.client_info?.android_client_info?.package_name===expectedPackage);
  if(project!==expectedProject||!match||!url){
    console.error('FIREBASE_CONFIG=INVALID: project ID, package name or RTDB URL does not match');
    process.exit(1);
  }
  console.log('FIREBASE_CONFIG=PASS: project '+expectedProject+', package '+expectedPackage+', RTDB URL present');
  console.log('This does not verify production permissions or FCM delivery.');
} catch(error){
  console.error('FIREBASE_CONFIG=INVALID_JSON');process.exit(1);
}
