import test from 'node:test';
import assert from 'node:assert/strict';
import { c2MatchRule, c2EvalAndFireRules } from './worker.js';

// Trigger screen_off: declanșare când ecranul e oprit, cu fereastră orară opțională
// evaluată în ora LOCALĂ a telefonului (ts epoch + tzo offset). Video/foto de regulă
// primesc params.fp = "fr" (retenție 7 zile, prefix R2 separat).

const TZO = 2 * 3600; // EET (iarnă)
// epoch-ul pentru un ceas local (tratate ca UTC) minus offsetul
const atLocal = (hh, mm) => Date.UTC(2026, 11, 10, hh, mm, 0) - TZO * 1000;
const pb = (over = {}) => ({ hb: true, scr_on: false, ts: atLocal(23, 30), tzo: TZO, fg: '', bat: 80, screen: '', ...over });

function rule(over = {}) {
  return {
    id: 'r1', name: 'Noapte', enabled: true, lastFired: null, cooldown_s: 300,
    trigger: { type: 'screen_off' }, actions: ['camera_video'], params: {}, ...over
  };
}

// ── c2MatchRule ──────────────────────────────────────────────
test('screen_off: ecran oprit, fără fereastră → match', () => {
  assert.equal(c2MatchRule(rule(), pb()), true);
});
test('screen_off: ecran aprins → nu match', () => {
  assert.equal(c2MatchRule(rule(), pb({ scr_on: true })), false);
});
test('screen_off: app vechi (fără scr_on) → nu match', () => {
  assert.equal(c2MatchRule(rule(), pb({ scr_on: undefined })), false);
  assert.equal(c2MatchRule(rule(), {}), false);
});
test('fereastră 22:00–07:00: 23:30 → în fereastră', () => {
  assert.equal(c2MatchRule(rule({ trigger: { type: 'screen_off', window: { from: '22:00', to: '07:00' } } }), pb()), true);
});
test('fereastră 22:00–07:00: 12:00 → în afara', () => {
  assert.equal(c2MatchRule(rule({ trigger: { type: 'screen_off', window: { from: '22:00', to: '07:00' } } }), pb({ ts: atLocal(12, 0) })), false);
});
test('fereastră care trece de miezul nopții: 06:59 → intra, 07:00 → nu (graniță)', () => {
  const r = rule({ trigger: { type: 'screen_off', window: { from: '22:00', to: '07:00' } } });
  assert.equal(c2MatchRule(r, pb({ ts: atLocal(6, 59) })), true);
  assert.equal(c2MatchRule(r, pb({ ts: atLocal(7, 0) })), false);
});
test('fereastră de zi 07:00–22:00: 12:00 → intra, 06:59 → nu', () => {
  const r = rule({ trigger: { type: 'screen_off', window: { from: '07:00', to: '22:00' } } });
  assert.equal(c2MatchRule(r, pb({ ts: atLocal(12, 0) })), true);
  assert.equal(c2MatchRule(r, pb({ ts: atLocal(6, 59) })), false);
});
test('ora locală a telefonului contează (tzo), nu UTC-ul brut al ts', () => {
  const r = rule({ trigger: { type: 'screen_off', window: { from: '22:00', to: '07:00' } } });
  const tsNoonUtc = Date.UTC(2026, 11, 10, 12, 0, 0);
  // UTC+12 → local 00:00 → în fereastră (deși UTC-ul brut ar fi 12:00)
  assert.equal(c2MatchRule(r, pb({ ts: tsNoonUtc, tzo: 12 * 3600 })), true);
  // tzo=0 → 12:00 local → în afara ferestrei
  assert.equal(c2MatchRule(r, pb({ ts: tsNoonUtc, tzo: 0 })), false);
});
test('fără ts → nu putem evalua ora → nu match', () => {
  const r = rule({ trigger: { type: 'screen_off', window: { from: '22:00', to: '07:00' } } });
  assert.equal(c2MatchRule(r, pb({ ts: 0 })), false);
});
test('onlyflat: pose="flat" → match; up/other/fără pose (app vechi) → nu match', () => {
  const r = rule({ trigger: { type: 'screen_off', onlyflat: true } });
  assert.equal(c2MatchRule(r, pb({ pose: 'flat' })), true);
  assert.equal(c2MatchRule(r, pb({ pose: 'up' })), false);
  assert.equal(c2MatchRule(r, pb({ pose: 'other' })), false);
  assert.equal(c2MatchRule(r, pb()), false);
});
test('onlyflat + fereastră: ambele condiții se aplică', () => {
  const r = rule({ trigger: { type: 'screen_off', onlyflat: true, window: { from: '22:00', to: '07:00' } } });
  assert.equal(c2MatchRule(r, pb({ pose: 'flat' })), true);
  assert.equal(c2MatchRule(r, pb({ pose: 'flat', ts: atLocal(12, 0) })), false);
});
test('fără onlyflat: orice pose e acceptat', () => {
  assert.equal(c2MatchRule(rule(), pb({ pose: 'up' })), true);
  assert.equal(c2MatchRule(rule(), pb()), true);
});
test('until: dată trecută → nu match; viitoare → match', () => {
  const past = rule({ trigger: { type: 'screen_off', window: { from: '22:00', to: '07:00', until: '2026-01-01' } } });
  assert.equal(c2MatchRule(past, pb()), false);
  const future = rule({ trigger: { type: 'screen_off', window: { from: '22:00', to: '07:00', until: '2027-01-01' } } });
  assert.equal(c2MatchRule(future, pb()), true);
});

// ── c2EvalAndFireRules: injecția fp + queuing ─────────────────
function makeEnv(rules) {
  const store = new Map();
  if (rules.length) store.set('rules/uid-sc.json', JSON.stringify(rules));
  return {
    C2: {
      get: async (k) => (store.has(k) ? { text: async () => store.get(k) } : null),
      put: async (k, v) => { store.set(k, v); }
    },
    _store: store
  };
}

test('regulă screen_off declanșată → task cu params.fp="fr" în coadă', async () => {
  const env = makeEnv([rule()]);
  const fired = await c2EvalAndFireRules(env, 'uid-sc', pb());
  assert.equal(fired.length, 1);
  const q = JSON.parse(env._store.get('q/uid-sc.json'));
  assert.equal(q.length, 1);
  assert.equal(q[0].action, 'camera_video');
  assert.match(q[0].id, /^rule_r1_/);
  assert.equal(q[0].params.fp, 'fr');
  // lastFired scris înapoi
  const rules = JSON.parse(env._store.get('rules/uid-sc.json'));
  assert.ok(rules[0].lastFired > 0);
});
test('ecran aprins → regulă nu se declanșează, coada goală', async () => {
  const env = makeEnv([rule()]);
  const fired = await c2EvalAndFireRules(env, 'uid-sc', pb({ scr_on: true }));
  assert.equal(fired.length, 0);
  assert.equal(env._store.has('q/uid-sc.json'), false);
});
test('cooldown: a doua declanșare imediată e blocate', async () => {
  const env = makeEnv([rule()]);
  await c2EvalAndFireRules(env, 'uid-sc', pb());
  const fired2 = await c2EvalAndFireRules(env, 'uid-sc', pb());
  assert.equal(fired2.length, 0);
  const q = JSON.parse(env._store.get('q/uid-sc.json'));
  assert.equal(q.length, 1);
});
test('fp nu se pune pe acțiuni care nu generează fișiere', async () => {
  const env = makeEnv([rule({ actions: ['screenshot', 'gps'] })]);
  await c2EvalAndFireRules(env, 'uid-sc', pb());
  const q = JSON.parse(env._store.get('q/uid-sc.json'));
  assert.equal(q.length, 2);
  assert.equal(q.find(t => t.action === 'screenshot').params.fp, undefined);
  assert.equal(q.find(t => t.action === 'gps').params.fp, undefined);
});
test('params-existinge sunt păstrate alături de fp', async () => {
  const env = makeEnv([rule({ params: { secs: 10, front: 'auto' } })]);
  await c2EvalAndFireRules(env, 'uid-sc', pb());
  const q = JSON.parse(env._store.get('q/uid-sc.json'));
  assert.deepEqual(q[0].params, { secs: 10, front: 'auto', fp: 'fr' });
});
