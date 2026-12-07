import test, { before, after, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { initializeTestEnvironment, assertSucceeds, assertFails } from '@firebase/rules-unit-testing';
import { ref, set, update, get, query, orderByChild, limitToLast, serverTimestamp, onValue, goOffline, goOnline } from 'firebase/database';
let env;
const profile = (name='Vecino Uno',communityId='comunidad01',role='neighbor') => ({name,home:'311A',communityId,role});
const db = uid => uid ? env.authenticatedContext(uid).database('https://demo-comunidad-default-rtdb.firebaseio.com') : env.unauthenticatedContext().database('https://demo-comunidad-default-rtdb.firebaseio.com');
const path = 'communities/comunidad01/';
const feed = (uid, kind) => query(ref(db(uid),path+kind),orderByChild('createdAt'),limitToLast(50));
const message = (uid='one',name='Vecino Uno') => ({uid,name,home:'311A',text:'Hola',createdAt:serverTimestamp()});
const notice = () => ({authorUid:'admin',authorName:'Administrador',title:'Aviso',body:'Prueba',createdAt:serverTimestamp()});
before(async()=>{
  env=await initializeTestEnvironment({projectId:'demo-comunidad',database:{host:'127.0.0.1',port:9000,rules:await readFile('../database.rules.json','utf8')}});
});
after(async()=>{await env?.cleanup();});
beforeEach(async()=>{
  await env.withSecurityRulesDisabled(async ctx=>{
    // Reset the same emulator namespace used by db(); clearDatabase() targets projectId.
    await set(ref(ctx.database('https://demo-comunidad-default-rtdb.firebaseio.com')),{users:{one:profile(),two:profile('Vecino Dos'),admin:profile('Administrador','comunidad01','admin'),foreign:profile('Ajeno','otra')}});
  });
});
test('new user may create own neighbor profile and share housing',async()=>{
  await assertSucceeds(set(ref(db('new'),'users/new'),profile('Nuevo')));
  await assertSucceeds(set(ref(db('another'),'users/another'),profile('Otro')));
});
test('self-registration as admin and foreign community is denied',async()=>{
  await assertFails(set(ref(db('new'),'users/new'),profile('Nuevo','comunidad01','admin')));
  await assertFails(set(ref(db('new'),'users/new'),profile('Nuevo','otra')));
});
test('name is editable but role, community and home are immutable',async()=>{
  await assertSucceeds(update(ref(db('one'),'users/one'),{name:'Nombre nuevo'}));
  for(const patch of [{role:'admin'},{communityId:'otra'},{home:'999'},{extra:true}]) await assertFails(update(ref(db('one'),'users/one'),patch));
  await assertFails(set(ref(db('one'),'users/one'),null));
});
test('private profiles and device tokens cannot be read by neighbors',async()=>{
  await assertFails(get(ref(db('one'),'users/two')));await assertFails(get(ref(db('one'),'users')));
  await assertSucceeds(set(ref(db('one'),'deviceTokens/one/install'),{token:'demo-token',updatedAt:serverTimestamp()}));
  await assertFails(get(ref(db('two'),'deviceTokens/one')));
  await assertFails(set(ref(db('two'),'deviceTokens/one/install'),{token:'stolen',updatedAt:serverTimestamp()}));
  await assertSucceeds(set(ref(db('one'),'deviceTokens/one/install'),null));
});
test('neighbor cannot publish announcement directly or change role',async()=>{
  await assertFails(set(ref(db('one'),path+'announcements/n1'),notice()));
  await assertFails(update(ref(db('one'),'users/one'),{role:'admin'}));
});
test('admin creates immutable announcement, both roles read and open detail',async()=>{
  await assertSucceeds(set(ref(db('admin'),path+'announcements/n1'),notice()));
  await assertSucceeds(get(feed('one','announcements')));
  const snap=await assertSucceeds(get(ref(db('two'),path+'announcements/n1')));
  assert.equal(snap.val().title,'Aviso');
  await assertFails(update(ref(db('admin'),path+'announcements/n1'),{title:'Cambiar'}));
});
test('message identities and time cannot be forged',async()=>{
  await assertSucceeds(set(ref(db('one'),path+'messages/m1'),message()));
  for(const patch of [{uid:'two'},{name:'Falso'},{home:'99'},{createdAt:1},{extra:'oops'},{text:''},{text:'   '},{text:'x'.repeat(1001)}])
    await assertFails(set(ref(db('one'),path+'messages/m2'),{...message(),...patch}));
});
test('two Firebase clients receive message live without refresh',async()=>{
  const result=new Promise((resolve,reject)=>{
    let stop;const timeout=setTimeout(()=>{stop?.();reject(new Error('live listener timeout'));},8000);
    stop=onValue(feed('two','messages'),snapshot=>{if(snapshot.hasChild('live')){clearTimeout(timeout);stop();resolve(snapshot.child('live').val());}},reject);
  });
  await set(ref(db('one'),path+'messages/live'),message());
  assert.equal((await result).home,'311A');
});
test('product publication syncs to second client with valid owner and price',async()=>{
  const product={ownerUid:'one',ownerName:'Vecino Uno',home:'311A',name:'Pan',priceCLP:1500,status:'available',createdAt:serverTimestamp()};
  await assertSucceeds(set(ref(db('one'),path+'products/p1'),product));
  assert.equal((await get(feed('two','products'))).child('p1/priceCLP').val(),1500);
  await assertFails(update(ref(db('two'),path+'products/p1'),{status:'sold'}));
  await assertSucceeds(update(ref(db('one'),path+'products/p1'),{status:'sold'}));
  await assert.equal((await get(feed('two','products'))).child('p1/status').val(),'sold');
  await assertFails(update(ref(db('one'),path+'products/p1'),{status:'available'}));
  await assertFails(update(ref(db('one'),path+'products/p1'),{priceCLP:1}));
  for(const patch of [{priceCLP:-1},{priceCLP:1.5},{priceCLP:1000000001},{name:''},{ownerUid:'two'},{ownerName:'Falso'},{status:'invalid'}])
    await assertFails(set(ref(db('one'),path+'products/p2'),{...product,...patch}));
});
test('unauthenticated and foreign community access is denied for every feed',async()=>{
  for(const kind of ['messages','announcements','products']) {
    await assertFails(get(feed(null,kind)));await assertFails(get(feed('foreign',kind)));
  }
  await assertFails(set(ref(db(null),path+'messages/x'),message()));
  await assertFails(set(ref(db('foreign'),path+'messages/x'),message('foreign','Ajeno')));
  await assertFails(get(ref(db('foreign'),path+'announcements/x')));
});
test('unbounded collection queries are denied; bounded history is 50',async()=>{
  await assertFails(get(ref(db('one'),path+'messages')));
  await assertFails(get(query(ref(db('one'),path+'messages'),orderByChild('createdAt'),limitToLast(51))));
  await env.withSecurityRulesDisabled(async ctx=>{
    const posts=Object.fromEntries(Array.from({length:55},(_,i)=>['m'+i,{...message(),createdAt:i}]));
    await set(ref(ctx.database('https://demo-comunidad-default-rtdb.firebaseio.com'),path+'messages'),posts);
  });
  assert.equal((await get(feed('one','messages'))).size,50);
});
test('invalid and incomplete profiles are rejected',async()=>{
  for(const patch of [{name:''},{name:'   '},{home:'311/A'},{home:null},{role:'owner'},{communityId:null},{other:true}])
    await assertFails(set(ref(db('new'),'users/new'),{...profile(),...patch}));
});


test('alerts enforce owner, community, QoS delivery states and administrator transitions', async () => {
  const incident={id:'a1',communityId:'comunidad01',uid:'one',name:'Vecino Uno',home:'311A',
    createdAt:serverTimestamp(),state:'active',deliveryState:'pending'};
  await assertFails(set(ref(db('two'),path+'alerts/a1'),incident));
  await assertFails(set(ref(db('one'),path+'alerts/a1'),{...incident,id:'forged'}));
  await assertFails(set(ref(db('one'),path+'alerts/a2'),{...incident,id:'a2',createdAt:123}));
  await assertSucceeds(set(ref(db('one'),path+'alerts/a1'),incident));
  assert.equal((await assertSucceeds(get(feed('two','alerts')))).child('a1/state').val(),'active');
  await assertFails(update(ref(db('two'),path+'alerts/a1'),{deliveryState:'sent'}));
  await assertFails(update(ref(db('one'),path+'alerts/a1'),{state:'closed'}));
  await assertSucceeds(update(ref(db('one'),path+'alerts/a1'),{deliveryState:'sent'}));
  await assertFails(update(ref(db('one'),path+'alerts/a1'),{deliveryState:'pending'}));
  await assertSucceeds(update(ref(db('admin'),path+'alerts/a1'),{state:'attended'}));
  await assertSucceeds(update(ref(db('admin'),path+'alerts/a1'),{state:'closed'}));
  await assertFails(update(ref(db('admin'),path+'alerts/a1'),{state:'active'}));
  await assertFails(update(ref(db('admin'),path+'alerts/a1'),{home:'999'}));
  await assertFails(get(ref(db('foreign'),path+'alerts/a1')));
  await assertFails(get(ref(db(null),path+'alerts/a1')));
  await assertFails(get(ref(db('two'),path+'alerts')));
});

test('alert read receipts are per-UID, once only, and count unique residents', async () => {
  const alarm={id:'a1',communityId:'comunidad01',uid:'one',name:'Vecino Uno',home:'311A',
    createdAt:serverTimestamp(),state:'active',deliveryState:'pending'};
  await assertFails(set(ref(db('two'),path+'alertReads/missing/two'),{readAt:serverTimestamp()}));
  await env.withSecurityRulesDisabled(async ctx=>{
    await set(ref(ctx.database('https://demo-comunidad-default-rtdb.firebaseio.com'),path+'alerts/a1'),
      {...alarm,createdAt:Date.now()});
  });
  await assertFails(set(ref(db('one'),path+'alertReads/a1/two'),{readAt:serverTimestamp()}));
  await assertFails(set(ref(db('foreign'),path+'alertReads/a1/foreign'),{readAt:serverTimestamp()}));
  await assertFails(set(ref(db('two'),path+'alertReads/a1/two'),{readAt:1}));
  await assertSucceeds(set(ref(db('two'),path+'alertReads/a1/two'),{readAt:serverTimestamp()}));
  await assertFails(set(ref(db('two'),path+'alertReads/a1/two'),{readAt:serverTimestamp()}));
  await assertSucceeds(set(ref(db('one'),path+'alertReads/a1/one'),{readAt:serverTimestamp()}));
  const reads=await assertSucceeds(get(ref(db('admin'),path+'alertReads/a1')));
  assert.equal(reads.size,2);
});

test('P-ALM-OFF scenario B: RTDB offline write is pending, resumes once, and never claims MQTT sent',async()=>{
  const database=db('one');
  const id='offline-reconnect';
  const record={id,communityId:'comunidad01',uid:'one',name:'Vecino Uno',home:'311A',
    createdAt:serverTimestamp(),state:'active',deliveryState:'pending'};
  goOffline(database);
  try {
    let acknowledged=false;
    const write=set(ref(database,path+'alerts/'+id),record).then(()=>{acknowledged=true;});
    await new Promise(resolve=>setTimeout(resolve,250));
    assert.equal(acknowledged,false,'No false server acknowledgement while RTDB is offline');
    goOnline(database);
    await assertSucceeds(write);
    const stored=await assertSucceeds(get(ref(database,path+'alerts/'+id)));
    assert.equal(stored.child('id').val(),id);
    assert.equal(stored.child('deliveryState').val(),'pending',
      'RTDB reconnect cannot imply MQTT transport success');
    // Record the missing MQTT transport as an explicit error, using this same incident ID.
    await assertSucceeds(update(ref(database,path+'alerts/'+id),{deliveryState:'error'}));
    const records=await assertSucceeds(get(feed('one','alerts')));
    assert.equal(records.size,1,'Offline retries must not create duplicate incident records');
    assert.equal(records.child(id+'/deliveryState').val(),'error');
  } finally {
    goOnline(database);
  }
});
