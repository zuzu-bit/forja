import test from 'node:test';
import assert from 'node:assert/strict';
import { handleViuStore, forgetViu, defaultViuState, sanitizeViuState } from './viu-store.mjs';

function memStorage() {
  const m = new Map();
  return {
    async get(k) { return m.get(k); },
    async put(k, v) { m.set(k, v); },
    async delete(k) { return m.delete(k); },
  };
}
const readJSON = async (req) => ({ value: await req.json() });

test('viu-store: returns defaults, persists sanitized state, keeps max XP/scores and clears on forget', async () => {
  const s = memStorage();
  let r = await handleViuStore(new Request('https://x/v2/viu/state'), s, readJSON, 1000);
  assert.equal(r.status, 200);
  assert.deepEqual(await r.json(), defaultViuState());

  r = await handleViuStore(new Request('https://x/v2/viu/state', {
    method: 'PUT',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ bonusXp: 340, hat: 'crown', aura: 'solar', sfx: false, fog: true, scores: { forge: 1200, geo: 4100 }, unlocked: ['crown', 'bad!id'], checkins: ['2026-12-16', 'invalid'] }),
  }), s, readJSON, 2000);
  assert.equal(r.status, 200);
  const saved = await r.json();
  assert.equal(saved.bonusXp, 340);
  assert.equal(saved.hat, 'crown');
  assert.equal(saved.aura, 'solar');
  assert.equal(saved.sfx, false);
  assert.equal(saved.fog, true);
  assert.equal(saved.scores.forge, 1200);
  assert.equal(saved.scores.geo, 4100);
  assert.deepEqual(saved.checkins, ['2026-12-16']);
  assert(!saved.unlocked.includes('bad!id'));

  // Concurrent write with lower XP/score preserves monotonic max while updating selected gear
  r = await handleViuStore(new Request('https://x/v2/viu/state', {
    method: 'PUT',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ bonusXp: 100, hat: 'scout', aura: 'emerald', scores: { forge: 500, forest: 900 }, checkins: ['2026-12-15'] }),
  }), s, readJSON, 3000);
  const merged = await r.json();
  assert.equal(merged.bonusXp, 340);
  assert.equal(merged.hat, 'scout');
  assert.equal(merged.scores.forge, 1200);
  assert.equal(merged.scores.forest, 900);
  assert.deepEqual(merged.checkins, ['2026-12-15', '2026-12-16']);

  assert.equal(await forgetViu(s), 1);
  assert.equal(await forgetViu(s), 0);
  assert.equal(sanitizeViuState({ hat: 'nonexistent', bonusXp: -99 }, 5).hat, 'helmet');
  assert.equal(sanitizeViuState({ hat: 'nonexistent', bonusXp: -99 }, 5).bonusXp, 0);
});

test('viu-store: soldierOnly syncs Cazarma rank, points and equipped uniform monotonically without wiping web state', async () => {
  const s = memStorage();
  await handleViuStore(new Request('https://x/v2/viu/state', {
    method: 'PUT',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ bonusXp: 150, hat: 'scout', aura: 'emerald', scores: { forge: 700 } }),
  }), s, readJSON, 1000);

  let r = await handleViuStore(new Request('https://x/v2/viu/state', {
    method: 'PUT',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({
      soldierOnly: true,
      soldier: { earned: 185, balance: 125, rankIndex: 1, rankName: 'Soldat', streak: 3, equipped: { TORSO: 'tshirt_khaki', FEET: 'combat_boots', BAD: 'x' } },
    }),
  }), s, readJSON, 2000);
  assert.equal(r.status, 200);
  const afterPhone = await r.json();
  assert.equal(afterPhone.bonusXp, 150, 'web bonusXp preserved');
  assert.equal(afterPhone.hat, 'scout', 'web emblem preserved');
  assert.equal(afterPhone.scores.forge, 700, 'web game record preserved');
  assert.deepEqual(afterPhone.soldier, {
    earned: 185,
    balance: 125,
    rankIndex: 1,
    rankName: 'Soldat',
    streak: 3,
    equipped: { TORSO: 'tshirt_khaki', FEET: 'combat_boots' },
  });

  // Subsequent web PUT with lower soldier.earned keeps monotonic earned and equipped uniform
  r = await handleViuStore(new Request('https://x/v2/viu/state', {
    method: 'PUT',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ bonusXp: 210, hat: 'scout', aura: 'emerald', soldier: { earned: 120, balance: 120, rankIndex: 1, equipped: {} } }),
  }), s, readJSON, 3000);
  const merged = await r.json();
  assert.equal(merged.bonusXp, 210);
  assert.equal(merged.soldier.earned, 185);
  assert.deepEqual(merged.soldier.equipped, { TORSO: 'tshirt_khaki', FEET: 'combat_boots' });
});
