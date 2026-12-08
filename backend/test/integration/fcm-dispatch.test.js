import test, { before, after, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import { initializeApp, deleteApp } from 'firebase-admin/app';
import { getDatabase } from 'firebase-admin/database';
import { dispatchAnnouncement as dispatchToTestRecipients } from '../../dispatch.js';
const dispatchAnnouncement = args => dispatchToTestRecipients({ ...args,
  allowedRecipientUids: new Set(['administrator', 'neighbor', 'foreign'])
});

// This test exercises real Emulator Suite RTDB reads + sender decisions with
// an injectable FCM gateway. It does not claim delivery by Google's FCM network.
let app, db;
const communityId = 'comunidad01';
const announcement = (authorUid='administrator') => ({
  authorUid, authorName: 'Administrador',
  title: 'Reunión de vecinos', body: 'Encuentro a las 19:00',
  createdAt: Date.now()
});

before(async () => {
  assert.ok(process.env.FIREBASE_DATABASE_EMULATOR_HOST,
    'This suite must run only with Firebase Database Emulator');
  app = initializeApp({
    projectId: 'demo-comunidad',
    databaseURL: 'https://demo-comunidad-default-rtdb.firebaseio.com'
  }, 'fcm-dispatch-emulator-tests');
  db = getDatabase(app);
});
after(async () => {
  await db?.goOffline();
  if (app) await deleteApp(app);
});
beforeEach(async () => {
  await db.ref('users').set({
    administrator: {name:'Administrador',home:'100A',communityId,role:'admin'},
    neighbor: {name:'Vecina',home:'100B',communityId,role:'neighbor'},
    foreign: {name:'Ajena',home:'999',communityId:'otra',role:'neighbor'}
  });
  await db.ref('deviceTokens').set({
    administrator: {device1:{token:'admin-token',updatedAt:Date.now()}},
    neighbor: {device1:{token:'neighbor-token',updatedAt:Date.now()},
      duplicate:{token:'neighbor-token',updatedAt:Date.now()}},
    foreign: {device1:{token:'foreign-token',updatedAt:Date.now()}}
  });
});

test('FCM dispatcher reads RTDB, selects only two devices in same community', async () => {
  const state = {done:{},deliveries:{}};
  let saves=0;
  const messages=[];
  const args = {db,cid:communityId,id:'announcement-1',value:announcement(),state,
    persist:async()=>{saves++;},
    send:async payload=>{messages.push(payload);return 'mock-accepted';}};
  const result = await dispatchAnnouncement(args);
  assert.equal(result.status,'handled');
  assert.equal(result.delivered,2);
  assert.equal(messages.length,2);
  assert.deepEqual(messages.map(m=>m.token).sort(),['admin-token','neighbor-token']);
  for (const payload of messages) {
    assert.deepEqual(payload.data,{communityId,announcementId:'announcement-1'});
    assert.equal(payload.notification,undefined);
  }
  const repeat = await dispatchAnnouncement(args);
  assert.equal(repeat.status,'already-handled');
  assert.equal(messages.length,2);
  assert.ok(saves>=5);
});

test('FCM dispatcher rejects announcements from non-admin authors', async () => {
  const calls=[];
  const result=await dispatchAnnouncement({
    db,send:async p=>calls.push(p),cid:communityId,id:'forged',
    value:announcement('neighbor'),state:{done:{},deliveries:{}},
    persist:async()=>{}
  });
  assert.equal(result.status,'rejected');
  assert.deepEqual(calls,[]);
});

test('FCM dispatcher does not automatically retry an uncertain transport result', async () => {
  const state={done:{},deliveries:{}};
  let attempts=0;
  const args={db,cid:communityId,id:'unstable',value:announcement(),state,
    persist:async()=>{},send:async()=>{attempts++;throw new Error('transport timeout');}};
  const first=await dispatchAnnouncement(args);
  assert.equal(first.status,'handled');
  assert.equal(first.uncertain,2);
  assert.equal(attempts,2);
  const second=await dispatchAnnouncement(args);
  assert.equal(second.status,'already-handled');
  assert.equal(attempts,2);
});
