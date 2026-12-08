import { recipients, validAnnouncement, envelope, deliverOne } from './delivery.js';

function validTestUid(uid) {
  return typeof uid === 'string' && uid.length > 0 && uid.length <= 128 &&
    !/[\s.,#$\[\]\/\x00-\x1f\x7f*]/u.test(uid);
}

export function parseTestRecipientUids(value) {
  const uids = typeof value === 'string' ? value.split(',').map(uid => uid.trim()) : [];
  if (!uids.length || !uids.every(validTestUid))
    throw new Error('Set FCM_TEST_RECIPIENT_UIDS to explicit comma-separated test account UIDs.');
  return new Set(uids);
}

/**
 * RTDB -> FCM dispatch. The send dependency is injectable for an emulator-backed
 * integration test, but production must provide Admin SDK messaging.send().
 */
export async function dispatchAnnouncement({ db, send, cid, id, value, state, persist, allowedRecipientUids }) {
  if (!(allowedRecipientUids instanceof Set) || !allowedRecipientUids.size ||
      !Array.from(allowedRecipientUids).every(validTestUid))
    throw new Error('A nonempty test recipient UID allowlist is required.');
  const job = cid + '/' + id;
  if (state.done[job]) return { status: 'already-handled', delivered: 0, invalid: 0, uncertain: 0 };
  const author = (await db.ref('users/' + value.authorUid).get()).val();
  if (!validAnnouncement(value, author, cid))
    return { status: 'rejected', delivered: 0, invalid: 0, uncertain: 0 };
  const users = (await db.ref('users').get()).val();
  const devices = (await db.ref('deviceTokens').get()).val();
  let delivered = 0, invalid = 0, uncertain = 0;
  const allowedUsers = Object.fromEntries(Object.entries(users ?? {}).filter(([uid]) => allowedRecipientUids.has(uid)));
  const otherTokens = new Set(Object.entries(devices ?? {}).flatMap(([uid, entries]) =>
    allowedRecipientUids.has(uid) ? [] : Object.values(entries ?? {}).map(device => device?.token)));
  for (const recipient of recipients(allowedUsers, devices, cid)) {
    if (otherTokens.has(recipient.token)) continue;
    const key = job + '/' + recipient.key;
    // Check membership and token ownership again, immediately before delivery.
    const member = (await db.ref('users/' + recipient.uid).get()).val();
    const currentDevices = (await db.ref('deviceTokens/' + recipient.uid).get()).val();
    if (member?.communityId !== cid ||
        !Object.values(currentDevices ?? {}).some(d => d.token === recipient.token)) continue;
    const result = await deliverOne({
      state: state.deliveries,
      key,
      persist,
      send: () => send(envelope(cid, id, recipient.token))
    });
    if (result === 'sent') delivered++;
    else if (result === 'invalid') invalid++;
    else if (result === 'uncertain') uncertain++;
  }
  state.done[job] = true;
  await persist();
  return { status: 'handled', delivered, invalid, uncertain };
}
