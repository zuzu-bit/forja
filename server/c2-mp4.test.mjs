import test from 'node:test';
import assert from 'node:assert/strict';
import worker, { route } from './worker.js';

// Video ecran → MP4 (coada forja-c2-mp4): testele acoperă "lipirile" (glue) care
// nu au nevoie de ffmpeg — endpoint-ul part=mp4, producer-ul din POST-ul
// rezultatului, și calele no-op/idempotente ale consumer-ului. Codificarea
// reală (wasm) e validată separat de /tmp/ffwasm/proto.mjs (PROTO_OK).

const ADMIN = 'k';
const UID = 'uid-abcdef12';
const KEY = `r/${UID}/1797009050_rec1.json`;
const MP4KEY = `r/${UID}/1797009050_rec1.mp4`;
const MP4 = new TextEncoder().encode('ftyp\x00\x00isom-MP4-BYTES');

function makeEnv({ store = new Map() } = {}) {
  return {
    ADMIN_KEY: ADMIN,
    C2: {
      get: async (key) => {
        const v = store.get(key);
        if (v === undefined) return null;
        if (v instanceof Uint8Array) return { body: new Blob([v]) };
        return { text: async () => v, body: new Blob([v]) };
      },
      put: async (key, val) => { store.set(key, val); return {}; },
    },
  };
}

function get(env, path, headers = {}) {
  const request = new Request('https://api.forja.test' + path, { headers });
  return route(request, env, new URL(request.url), {});
}

const q = encodeURIComponent;
const REC = (extra = {}) => JSON.stringify({
  id: 'rec1', action: 'screen_recording', ok: true, at: 1797009050,
  data: { status: 'ok', ct: 'image/jpeg', frames: ['ZnJhbWUx', 'ZnJhbWUy'], step_ms: 1000, w: 720, h: 1280, ...extra },
});

test('part=mp4: gata → 200 video/mp4 + content-disposition', async () => {
  const store = new Map([[KEY, REC({ mp4: MP4KEY, mp4_kb: 1300 })], [MP4KEY, MP4]]);
  const res = await get(makeEnv({ store }), `/admin/api/c2/result-media?key=${q(KEY)}&part=mp4`, { 'X-Admin': ADMIN });
  assert.equal(res.status, 200);
  assert.equal(res.headers.get('content-type'), 'video/mp4');
  assert.match(res.headers.get('content-disposition') || '', /attachment; filename="rec1\.mp4"/);
  assert.deepEqual(new Uint8Array(await res.arrayBuffer()), MP4);
});

test('part=mp4: încă se codifică (fără d.mp4) → 409', async () => {
  const store = new Map([[KEY, REC()]]);
  const res = await get(makeEnv({ store }), `/admin/api/c2/result-media?key=${q(KEY)}&part=mp4`, { 'X-Admin': ADMIN });
  assert.equal(res.status, 409);
});

test('part=mp4: cheie MP4 invalidă (nu e r/…) → 400', async () => {
  const store = new Map([[KEY, REC({ mp4: 'nu/e/cheie' })]]);
  const res = await get(makeEnv({ store }), `/admin/api/c2/result-media?key=${q(KEY)}&part=mp4`, { 'X-Admin': ADMIN });
  assert.equal(res.status, 400);
});

test('part=mp4: d.mp4 setat dar obiectul lipsește (a expirat) → 409', async () => {
  const store = new Map([[KEY, REC({ mp4: MP4KEY })]]); // fără MP4KEY în store
  const res = await get(makeEnv({ store }), `/admin/api/c2/result-media?key=${q(KEY)}&part=mp4`, { 'X-Admin': ADMIN });
  assert.equal(res.status, 409);
});

test('part=mp4: fără cheia de admin → 403', async () => {
  const res = await get(makeEnv(), `/admin/api/c2/result-media?key=${q(KEY)}&part=mp4`);
  assert.equal(res.status, 403);
});

// ── Producer: POST /v1/c2/result (rută a telefonului, auth injectat) ──────
function postResult(env, body, uid = UID) {
  const request = new Request('https://api.forja.test/v1/c2/result', {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify(body),
  });
  return route(request, env, new URL(request.url), {}, async () => uid);
}

test('producer: screen_recording cu cadre → un mesaj {key} pe C2MP4', async () => {
  const sent = [];
  const env = makeEnv();
  env.C2MP4 = { send: async (m) => { sent.push(m); } };
  const res = await postResult(env, {
    id: 'rec1', ok: true, action: 'screen_recording',
    data: { status: 'ok', ct: 'image/jpeg', frames: ['ZnJhbWUx', 'ZnJhbWUy'], step_ms: 1000, w: 720, h: 1280 },
  });
  assert.equal(res.status, 200);
  assert.equal(sent.length, 1);
  assert.match(sent[0].key, new RegExp(`^r/${UID}/\\d+_rec1\\.json$`));
});

test('producer: screenshot → nu se trimite nimic pe coadă', async () => {
  const sent = [];
  const env = makeEnv();
  env.C2MP4 = { send: async (m) => { sent.push(m); } };
  const res = await postResult(env, {
    id: 'shot1', ok: true, action: 'screenshot',
    data: { status: 'ok', ct: 'image/jpeg', b64: 'x' },
  });
  assert.equal(res.status, 200);
  assert.equal(sent.length, 0);
});

test('producer: screen_recording fără cadre → nu se trimite nimic', async () => {
  const sent = [];
  const env = makeEnv();
  env.C2MP4 = { send: async (m) => { sent.push(m); } };
  const res = await postResult(env, {
    id: 'rec0', ok: true, action: 'screen_recording',
    data: { status: 'ok', frames: [] },
  });
  assert.equal(res.status, 200);
  assert.equal(sent.length, 0);
});

test('producer: fără binding C2MP4 → 200 (best-effort, nu eșuează POST-ul)', async () => {
  const env = makeEnv(); // fără C2MP4
  const res = await postResult(env, {
    id: 'rec1', ok: true, action: 'screen_recording',
    data: { status: 'ok', frames: ['ZnJhbWUx'] },
  });
  assert.equal(res.status, 200);
  const rec = await res.json();
  assert.equal(rec.ok, true);
});

// ── Consumer: worker.queue(batch, env) — doar calele care nu ating ffmpeg ──
function fakeMsg(body) {
  const m = { body, acked: false, retried: false };
  m.ack = () => { m.acked = true; };
  m.retry = () => { m.retried = true; };
  return m;
}

test('consumer: record inexistent → ack, fără transcodare', async () => {
  const store = new Map(); // gol
  const env = makeEnv({ store });
  const m = fakeMsg({ key: `r/${UID}/123_gone.json` });
  await worker.queue({ messages: [m] }, env);
  assert.equal(m.acked, true);
  assert.equal(m.retried, false);
  assert.equal(store.size, 0);
});

test('consumer: rezultat care NU e screen_recording → ack', async () => {
  const store = new Map([[`r/${UID}/123_shot.json`, JSON.stringify({ id: 's', ok: true, action: 'screenshot', data: { b64: 'x' } })]]);
  const env = makeEnv({ store });
  const m = fakeMsg({ key: `r/${UID}/123_shot.json` });
  await worker.queue({ messages: [m] }, env);
  assert.equal(m.acked, true);
  assert.equal(m.retried, false);
});

test('consumer: deja transcodat (d.mp4 setat) → ack, fără recodificare (idempotent)', async () => {
  const rec = { id: 'rec1', ok: true, action: 'screen_recording', data: { frames: ['ZnJhbWUx'], mp4: MP4KEY, mp4_kb: 1300 } };
  const store = new Map([[KEY, JSON.stringify(rec)]]);
  const env = makeEnv({ store });
  const m = fakeMsg({ key: KEY });
  await worker.queue({ messages: [m] }, env);
  assert.equal(m.acked, true);
  assert.equal(m.retried, false);
  // store nemodificat — nu s-a rescris recordul (c2GetFfmpeg nu a fost apelat).
  assert.equal(JSON.parse(store.get(KEY)).data.mp4, MP4KEY);
});

test('consumer: cheie invalidă → retry (nu crash)', async () => {
  const env = makeEnv();
  const m = fakeMsg({ key: 'bad-key-fara-slash' });
  await worker.queue({ messages: [m] }, env);
  assert.equal(m.retried, true);
  assert.equal(m.acked, false);
});
