import test from 'node:test';
import assert from 'node:assert/strict';
import {
  handlePublicTrialApi,
  handleOwnerTrialApi,
  buildInviteEmail,
  PLAY_OPTIN_URL
} from './trial-invites.mjs';

function makeR2() {
  const map = new Map();
  return {
    async get(key) {
      if (!map.has(key)) return null;
      const val = map.get(key);
      return { async text() { return val; } };
    },
    async put(key, val) {
      map.set(key, String(val));
    }
  };
}

test('trial-invites: public signup validates email, deduplicates, and updates spots', async () => {
  const env = { RECORDS: makeR2() };

  const bad = await handlePublicTrialApi(
    new Request('https://forja-insights.test/v2/public/trial-signup', {
      method: 'POST',
      headers: { 'content-type': 'application/json', Origin: 'https://forja-9i7.pages.dev' },
      body: JSON.stringify({ email: 'invalid-email' })
    }),
    env,
    '/v2/public/trial-signup'
  );
  assert.equal(bad.status, 400);
  assert.equal(bad.headers.get('access-control-allow-origin'), 'https://forja-9i7.pages.dev');

  const ok = await handlePublicTrialApi(
    new Request('https://forja-insights.test/v2/public/trial-signup', {
      method: 'POST',
      headers: { 'content-type': 'application/json', Origin: 'https://forja-9i7.pages.dev' },
      body: JSON.stringify({ email: '  Recrut.Test@Gmail.com ', name: 'Andrei', lang: 'ro' })
    }),
    env,
    '/v2/public/trial-signup'
  );
  assert.equal(ok.status, 200);
  const data = await ok.json();
  assert.equal(data.ok, true);
  assert.equal(data.email, 'recrut.test@gmail.com');
  assert.equal(data.status, 'pending');
  assert.equal(data.spotsLeft, 99);
  assert.equal(data.playUrl, PLAY_OPTIN_URL);

  const dup = await handlePublicTrialApi(
    new Request('https://forja-insights.test/v2/public/trial-signup', {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ email: 'recrut.test@gmail.com' })
    }),
    env,
    '/v2/public/trial-signup'
  );
  const dupData = await dup.json();
  assert.equal(dupData.alreadyRegistered, true);

  const spots = await (await handlePublicTrialApi(
    new Request('https://forja-insights.test/v2/public/trial-spots'),
    env,
    '/v2/public/trial-spots'
  )).json();
  assert.equal(spots.claimed, 1);
  assert.equal(spots.spotsLeft, 99);
});

test('trial-invites: non-owner gets isOwner=false on GET and 403 on mutations', async () => {
  const env = { RECORDS: makeR2() };
  const getRes = await handleOwnerTrialApi(
    new Request('https://forja-insights.test/insights/api/trial-testers'),
    env,
    'randomUid123',
    'user@example.com',
    '/insights/api/trial-testers'
  );
  assert.equal(getRes.status, 200);
  assert.deepEqual(await getRes.json(), { ok: true, isOwner: false });

  const postRes = await handleOwnerTrialApi(
    new Request('https://forja-insights.test/insights/api/trial-testers/add', {
      method: 'POST',
      body: JSON.stringify({ email: 'a@gmail.com' })
    }),
    env,
    'randomUid123',
    'user@example.com',
    '/insights/api/trial-testers/add'
  );
  assert.equal(postRes.status, 403);
});

test('trial-invites: owner configures Gmail Apps Script webhook and sends HTML invitation', async () => {
  const env = { RECORDS: makeR2() };
  const ownerUid = '7dCgW3ay1Nc3yj5g0UVJSAiEUeK2';
  const ownerMail = 'lili77@gmail.com';

  await handleOwnerTrialApi(
    new Request('https://forja-insights.test/insights/api/trial-testers/add', {
      method: 'POST',
      body: JSON.stringify({ email: 'prieten@gmail.com', name: 'Elena', lang: 'ro' })
    }),
    env,
    ownerUid,
    ownerMail,
    '/insights/api/trial-testers/add'
  );

  const sentPayloads = [];
  const fakeFetch = async (url, init) => {
    const parsed = JSON.parse(init.body);
    sentPayloads.push({ url, parsed });
    return new Response(JSON.stringify({ ok: true, sentTo: parsed.to || 'ping' }), { status: 200 });
  };

  const cfgRes = await handleOwnerTrialApi(
    new Request('https://forja-insights.test/insights/api/trial-testers/config', {
      method: 'POST',
      body: JSON.stringify({ webhookUrl: 'https://script.google.com/macros/s/AKfycbxTestWebhook12345/exec' })
    }),
    env,
    ownerUid,
    ownerMail,
    '/insights/api/trial-testers/config',
    fakeFetch
  );
  assert.equal(cfgRes.status, 200);
  const cfg = await cfgRes.json();
  assert.equal(cfg.webhookConfigured, true);
  assert.equal(sentPayloads.length, 1);
  assert.equal(sentPayloads[0].parsed.ping, true);

  const invRes = await handleOwnerTrialApi(
    new Request('https://forja-insights.test/insights/api/trial-testers/invite', {
      method: 'POST',
      body: JSON.stringify({ allPending: true })
    }),
    env,
    ownerUid,
    ownerMail,
    '/insights/api/trial-testers/invite',
    fakeFetch
  );
  assert.equal(invRes.status, 200);
  const inv = await invRes.json();
  assert.deepEqual(inv.sent, ['prieten@gmail.com']);
  assert.equal(inv.testers[0].status, 'invited');
  assert.ok(inv.testers[0].invitedAt > 0);
  assert.equal(sentPayloads.length, 2);
  assert.equal(sentPayloads[1].parsed.to, 'prieten@gmail.com');
  assert.match(sentPayloads[1].parsed.htmlBody, /play\.google\.com\/apps\/internaltest\/4699845232313979490/);

  const builtEn = buildInviteEmail({ email: 'alex@gmail.com', name: 'Alex', lang: 'en' });
  assert.match(builtEn.subject, /Google Play VIP Early Access/);
  assert.match(builtEn.htmlBody, /Alex/);
});
