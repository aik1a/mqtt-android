import { test } from 'node:test';
import assert from 'node:assert/strict';
import { dispatchAnnouncement, parseTestRecipientUids } from '../dispatch.js';

test('sender requires explicit test UIDs and rejects empty or wildcard entries', () => {
  for (const value of [undefined, '', ' ', '*', 'test-uid,', 'test-uid, *', 'x/y'])
    assert.throws(() => parseTestRecipientUids(value), /FCM_TEST_RECIPIENT_UIDS/);
  assert.deepEqual([...parseTestRecipientUids(' test-uid, test-uid, other-test ')], ['test-uid', 'other-test']);
});

test('dispatch without valid allowlist never touches the database or send', async () => {
  for (const allowedRecipientUids of [undefined, new Set(), new Set(['*'])])
    await assert.rejects(dispatchAnnouncement({ allowedRecipientUids,
      db: { ref: () => assert.fail('database touched') }, send: () => assert.fail('sent')
    }), /allowlist/);
});

test('only allowlisted UID receives matching announcement; shared and unknown tokens are skipped', async () => {
  const cid = 'comunidad01';
  const users = { admin: { role: 'admin', communityId: cid },
    test: {role: 'neighbor', communityId: cid}, unknown: {role: 'neighbor', communityId: cid},
    foreign: {role: 'neighbor', communityId: 'other'} };
  const deviceTokens = { test: { clean: {token: 'test-token'}, shared: {token: 'shared'} },
    unknown: { private: {token: 'not-test'}, shared: {token: 'shared'} }, foreign: { d: {token: 'foreign'} } };
  const data = { users, deviceTokens };
  const messages = [];
  const result = await dispatchAnnouncement({
    db: { ref: path => ({ get: async () => ({ val: () => path.split('/').reduce((o, k) => o?.[k], data) }) }) },
    cid, id: 'announcement-1', value: {authorUid: 'admin', title: 'Test', body: 'Only test', createdAt: 1},
    state: { done: {}, deliveries: {} }, persist: async () => {},
    allowedRecipientUids: new Set(['test', 'foreign']), send: async msg => messages.push(msg)
  });
  assert.equal(result.delivered, 1);
  assert.deepEqual(messages.map(({token, data}) => ({token, data})),
    [{token: 'test-token', data: {communityId: cid, announcementId: 'announcement-1'}}]);
});
