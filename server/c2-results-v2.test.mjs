import test from 'node:test';
import assert from 'node:assert/strict';
import { route } from './worker.js';

// /admin/api/c2/results — index v2 {k, x:lightened}.
// Regresie: pe dispozitivul aglomerat (5× screen_recording de 3.7MB), polling-ul
// făcea JSON.parse pe fișierele integrale → depășea limita de CPU Cloudflare →
// 503 "error code: 1102" → panoul afișa "niciun rezultat". Fix: rezultatul
// lightened se scrie în index la postare; polling-ul NU mai fetch-uiște fișiere.
const ADMIN = 'k';
const UID = 'uid-abcdef12';
const IDX = `r/${UID}/_index_cmd.json`;

function makeEnv(preseed) {
  const store = new Map(preseed || []);
  return {
    ADMIN_KEY: ADMIN,
    C2: {
      get: async (key) => (store.has(key) ? { text: async () => store.get(key) } : null),
      put: async (key, val) => { store.set(key, val); },
    },
    _store: store,
  };
}

function call(env, path, { headers = {}, method = 'GET', body, auth } = {}) {
  const request = new Request('https://api.forja.test' + path, {
    method,
    headers: body ? { ...headers, 'content-type': 'application/json' } : headers,
    body: body ? JSON.stringify(body) : undefined,
  });
  return route(request, env, new URL(request.url), {}, auth);
}

const BIG_FRAMES = Array.from({ length: 50 }, (_, i) => 'ZnJhbWU'.repeat(500) + i);

test('v2 read: rezultatele vin din index FĂRĂ a fetch fișierele (fișierele inexistente încă apar)', async () => {
  const idx = [
    { k: `r/${UID}/1797009999_rec1.json`, x: { id: 'rec1', ok: true, action: 'screen_recording', err: null, at: 1797009999, data: { status: 'ok', ct: 'image/jpeg', n: 50, step_ms: 333, duration_s: 17, size_kb: 5859, w: 720, h: 1560, truncated: false, fails: null, key: `r/${UID}/1797009999_rec1.json` } } },
    { k: `r/${UID}/1797009000_cam1.json`, x: { id: 'cam1', ok: true, action: 'camera_video', err: null, at: 1797009000, data: { status: 'ok', file_url: '/admin/file?k=x.mp4', size_kb: 1200 } } },
  ];
  // NOTE: record files deliberately NOT in the store — the v2 poll must not need them.
  const env = makeEnv([[IDX, JSON.stringify(idx)]]);
  const res = await call(env, `/admin/api/c2/results?uid=${UID}&limit=100`, { headers: { 'X-Admin': ADMIN } });
  assert.equal(res.status, 200);
  const body = await res.json();
  assert.equal(body.results.length, 2);
  assert.equal(body.results[0].action, 'screen_recording');
  assert.equal(body.results[0].data.n, 50);
  assert.equal(body.results[1].action, 'camera_video');
});

test('v1 legacy read: chei stringuri → fetch + lighten (comportament vechi, până la migrație)', async () => {
  const keyRec = `r/${UID}/1797009050_rec1.json`;
  const rec = { id: 'rec1', action: 'screen_recording', ok: true, at: 1797009050, data: { status: 'ok', ct: 'image/jpeg', frames: ['ZnJhbWUx', 'ZnJhbWUy'], step_ms: 1000, w: 720, h: 1280 } };
  const env = makeEnv([[IDX, JSON.stringify([keyRec])], [keyRec, JSON.stringify(rec)]]);
  const res = await call(env, `/admin/api/c2/results?uid=${UID}`, { headers: { 'X-Admin': ADMIN } });
  assert.equal(res.status, 200);
  const body = await res.json();
  assert.equal(body.results.length, 1);
  assert.equal(body.results[0].data.n, 2);
  assert.ok(!('frames' in body.results[0].data));
});

test('write: screen_recording → intrare v2 lightened în index, fișierul complet pe R2', async () => {
  const env = makeEnv([]);
  const res = await call(env, `/v1/c2/result`, {
    method: 'POST', headers: {}, auth: async () => UID,
    body: { id: 't_rec', ok: true, action: 'screen_recording', data: { status: 'ok', ct: 'image/jpeg', frames: BIG_FRAMES, step_ms: 333, w: 720, h: 1560 } },
  });
  assert.equal(res.status, 200);
  const idx = JSON.parse(env._store.get(IDX));
  assert.equal(idx.length, 1);
  const e = idx[0];
  assert.equal(typeof e, 'object');
  assert.ok(e.k.startsWith(`r/${UID}/`) && e.k.endsWith('_t_rec.json'));
  assert.equal(e.x.data.n, 50);
  assert.equal(e.x.data.step_ms, 333);
  assert.ok(!('frames' in e.x.data), 'frames NU trebuie să fie în index');
  // fișierul de pe R2 rămâne intact (cu frames) — result-media continuă să funcționeze
  const fileRec = JSON.parse(env._store.get(e.k));
  assert.equal(fileRec.data.frames.length, 50);
  // indexul v2 e mic (fără frames)
  assert.ok(env._store.get(IDX).length < 2000);
});

test('write: screenshot → intrare v2 cu size_kb, fără b64', async () => {
  const b64 = Buffer.alloc(2048, 7).toString('base64');
  const env = makeEnv([]);
  const res = await call(env, `/v1/c2/result`, {
    method: 'POST', headers: {}, auth: async () => UID,
    body: { id: 't_shot', ok: true, action: 'screenshot', data: { status: 'ok', ct: 'image/jpeg', b64 } },
  });
  assert.equal(res.status, 200);
  const e = JSON.parse(env._store.get(IDX))[0];
  assert.equal(e.x.data.size_kb, 2);
  assert.ok(e.x.data.key.endsWith('_t_shot.json'));
  assert.ok(!('b64' in e.x.data));
});

test('write: acțiune mică → x = rec complet (fără modificări)', async () => {
  const env = makeEnv([]);
  const res = await call(env, `/v1/c2/result`, {
    method: 'POST', headers: {}, auth: async () => UID,
    body: { id: 't_gps', ok: true, action: 'gps', data: { lat: 47.1, lon: 27.5 } },
  });
  assert.equal(res.status, 200);
  const e = JSON.parse(env._store.get(IDX))[0];
  assert.equal(e.x.data.lat, 47.1);
  assert.equal(e.x.action, 'gps');
});

test('read mixt v2+v1: ambele apar, sortate descrescător după at, limit respectat', async () => {
  const keyV1 = `r/${UID}/1797009500_old1.json`;
  const recV1 = { id: 'old1', action: 'gps', ok: true, at: 1797009500, data: { lat: 1, lon: 1 } };
  const idx = [
    { k: `r/${UID}/1797010000_new1.json`, x: { id: 'new1', ok: true, action: 'status', err: null, at: 1797010000, data: { battery: 90 } } },
    keyV1,
    { k: `r/${UID}/1797009000_new0.json`, x: { id: 'new0', ok: true, action: 'status', err: null, at: 1797009000, data: { battery: 80 } } },
  ];
  const env = makeEnv([[IDX, JSON.stringify(idx)], [keyV1, JSON.stringify(recV1)]]);
  const res = await call(env, `/admin/api/c2/results?uid=${UID}&limit=10`, { headers: { 'X-Admin': ADMIN } });
  const body = await res.json();
  assert.deepEqual(body.results.map((r) => r.id), ['new1', 'old1', 'new0']);
});
