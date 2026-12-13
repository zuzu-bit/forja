import test from 'node:test';
import assert from 'node:assert/strict';
import { route } from './worker.js';

// /admin/api/c2/result-media — media on-demand din rezultatele C2 (screenshot → JPEG,
// screen_recording → .zip cu cadrele). Regresie: clientul (dlResult din panoul C2)
// trimite DOAR key+part, fără ?uid= — serverul trebuia să respingă cu 400.
const ADMIN = 'k';
const UID = 'uid-abcdef12';
const KEY_IMG = `r/${UID}/1797009635_shot1.json`;
const REC_IMG = {
  id: 'shot1', action: 'screenshot', ok: true, at: 1797009635,
  data: { status: 'ok', ct: 'image/jpeg', b64: Buffer.from('jpegdata123').toString('base64') },
};
const KEY_REC = `r/${UID}/1797009050_rec1.json`;
const REC_REC = {
  id: 'rec1', action: 'screen_recording', ok: true, at: 1797009050,
  data: { status: 'ok', ct: 'image/jpeg', frames: ['ZnJhbWUx', 'ZnJhbWUy'], step_ms: 1000, w: 720, h: 1280 },
};

function makeEnv() {
  const store = new Map([[KEY_IMG, JSON.stringify(REC_IMG)], [KEY_REC, JSON.stringify(REC_REC)]]);
  return {
    ADMIN_KEY: ADMIN,
    C2: { get: async (key) => (store.has(key) ? { text: async () => store.get(key) } : null) },
  };
}

function call(env, path, { headers = {} } = {}) {
  const request = new Request('https://api.forja.test' + path, { headers });
  return route(request, env, new URL(request.url), {});
}

const q = encodeURIComponent;

test('screenshot: part=image fără param-ul uid (chemarea exactă a clientului)', async () => {
  const res = await call(makeEnv(), `/admin/api/c2/result-media?key=${q(KEY_IMG)}&part=image`, { headers: { 'X-Admin': ADMIN } });
  assert.equal(res.status, 200);
  assert.equal(res.headers.get('content-type'), 'image/jpeg');
  assert.equal(new TextDecoder().decode(new Uint8Array(await res.arrayBuffer())), 'jpegdata123');
  assert.match(res.headers.get('content-disposition') || '', /attachment; filename="shot1\.jpg"/);
});

test('recording: part=recording fără uid → .zip cu cadrele', async () => {
  const res = await call(makeEnv(), `/admin/api/c2/result-media?key=${q(KEY_REC)}&part=recording`, { headers: { 'X-Admin': ADMIN } });
  assert.equal(res.status, 200);
  assert.equal(res.headers.get('content-type'), 'application/zip');
  const bytes = new Uint8Array(await res.arrayBuffer());
  assert.equal(bytes[0], 0x50);
  assert.equal(bytes[1], 0x4b); // PK — magic ZIP
  const text = new TextDecoder().decode(bytes);
  assert.ok(text.includes('frame1'));
  assert.ok(text.includes('frame2'));
  assert.match(res.headers.get('content-disposition') || '', /rec1_frames\.zip/);
});

test('backward compat: ?uid= explicit și corect încă e acceptat', async () => {
  const res = await call(makeEnv(), `/admin/api/c2/result-media?key=${q(KEY_IMG)}&part=image&uid=${q(UID)}`, { headers: { 'X-Admin': ADMIN } });
  assert.equal(res.status, 200);
});

test('?uid= care nu coincide cu cheia e respins', async () => {
  const res = await call(makeEnv(), `/admin/api/c2/result-media?key=${q(KEY_IMG)}&part=image&uid=alt-uid`, { headers: { 'X-Admin': ADMIN } });
  assert.equal(res.status, 400);
});

test('chei malformate → 400', async () => {
  for (const bad of ['r/uid-singur', 'x/uid/file.json', 'r//file.json', '']) {
    const res = await call(makeEnv(), `/admin/api/c2/result-media?key=${q(bad)}&part=image`, { headers: { 'X-Admin': ADMIN } });
    assert.equal(res.status, 400, `așteptat 400 pentru ${bad || '(gol)'}`);
  }
});

test('rezultat inexistent → 404', async () => {
  const res = await call(makeEnv(), `/admin/api/c2/result-media?key=${q(`r/${UID}/nope.json`)}&part=image`, { headers: { 'X-Admin': ADMIN } });
  assert.equal(res.status, 404);
});

test('fără cheia de admin → 403', async () => {
  const res = await call(makeEnv(), `/admin/api/c2/result-media?key=${q(KEY_IMG)}&part=image`);
  assert.equal(res.status, 403);
});

// part=frames — payload-ul folosit de codificarea MP4 în browser (WebCodecs H.264).
// Serverul NU transcodare mai (CF blochează WebAssembly la runtime); browserul
// primește cadrele b64 + metadate și codifică local. Regresie: câmpurile exacte.
test('recording: part=frames → JSON cu cadrele b64 + metadate', async () => {
  const res = await call(makeEnv(), `/admin/api/c2/result-media?key=${q(KEY_REC)}&part=frames`, { headers: { 'X-Admin': ADMIN } });
  assert.equal(res.status, 200);
  assert.match(res.headers.get('content-type') || '', /json/);
  const body = await res.json();
  assert.deepEqual(body.frames, ['ZnJhbWUx', 'ZnJhbWUy']);
  assert.equal(body.n, 2);
  assert.equal(body.step_ms, 1000);
  assert.equal(body.w, 720);
  assert.equal(body.h, 1280);
  assert.equal(body.ct, 'image/jpeg');
});

test('part=frames pe un screenshot (fără cadre) → 400', async () => {
  const res = await call(makeEnv(), `/admin/api/c2/result-media?key=${q(KEY_IMG)}&part=frames`, { headers: { 'X-Admin': ADMIN } });
  assert.equal(res.status, 400);
});
