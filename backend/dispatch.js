import { recipients, validAnnouncement, envelope, deliverOne } from './delivery.js';

/**
 * RTDB -> FCM dispatch. The send dependency is injectable for an emulator-backed
 * integration test, but production must provide Admin SDK messaging.send().
 */
export async function dispatchAnnouncement({ db, send, cid, id, value, state, persist }) {
  const job = cid + '/' + id;
  if (state.done[job]) return { status: 'already-handled', delivered: 0, invalid: 0, uncertain: 0 };
  const author = (await db.ref('users/' + value.authorUid).get()).val();
  if (!validAnnouncement(value, author, cid))
    return { status: 'rejected', delivered: 0, invalid: 0, uncertain: 0 };
  const users = (await db.ref('users').get()).val();
  const devices = (await db.ref('deviceTokens').get()).val();
  let delivered = 0, invalid = 0, uncertain = 0;
  for (const recipient of recipients(users, devices, cid)) {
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
