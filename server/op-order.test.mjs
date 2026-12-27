import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildOpOrder,
  extractDayUsage,
  parseObjectivesFromNote,
  rollDailyReward,
  handleOpOrderStore,
  forgetOpOrder,
} from './op-order-store.mjs';
import { readJSON } from './insights-store.mjs';
import { localDate } from './site-time.mjs';

function memStorage() {
  const m = new Map();
  return {
    map: m,
    get: async k => m.get(k),
    put: async (k, v) => { m.set(k, v); },
    delete: async k => m.delete(k),
    list: async ({ prefix = '' } = {}) => {
      const out = new Map();
      for (const [k, v] of m) if (k.startsWith(prefix)) out.set(k, v);
      return out;
    },
  };
}

const NOW = Date.UTC(2026, 11, 27, 18, 0, 0); // 20:00 RO

test('extractDayUsage finds peak distraction app/hour and longest daytime offline window', () => {
  const today = localDate(NOW);
  const hours = Array(24).fill(0);
  hours[8] = 10;
  hours[9] = 12;
  hours[11] = 8;
  hours[13] = 14;
  hours[14] = 48; // peak scroll hour 14:00
  hours[15] = 25;
  hours[16] = 15;
  // 17:00..20:00 -> 0 min (3 hours offline!)
  const usage = {
    days: [{
      date: today,
      totalMin: 100,
      forjaMin: 22,
      hours,
      apps: [
        { label: 'FORJA', pkg: 'com.forja.app.research', minutes: 22, opens: 5, self: true },
        { label: 'TikTok', pkg: 'com.zhiliaoapp.musically', minutes: 73, opens: 14 },
        { label: 'Instagram', pkg: 'com.instagram.android', minutes: 27, opens: 8 },
      ],
    }],
  };
  const d = extractDayUsage(usage, NOW);
  assert.equal(d.date, today);
  assert.equal(d.totalMin, 100);
  assert.equal(d.topApp.label, 'TikTok');
  assert.equal(d.topApp.minutes, 73);
  assert.equal(d.peakHour, 14);
  assert.equal(d.peakMin, 48);
  assert.deepEqual(d.offlineWindow, { fromHour: 17, toHour: 20, hours: 3 });
});

test('parseObjectivesFromNote splits natural Romanian 1-line note into clean checkable tasks', () => {
  const items = parseObjectivesFromNote('mâine vreau să termin proiectul la mate și să rezolv 2 subiecte, repet cursul 4', 'ASSAULT_FOCUS', false);
  assert.equal(items.length, 3);
  assert.equal(items[0].text, 'Termin proiectul la mate');
  assert.equal(items[1].text, 'Rezolv 2 subiecte');
  assert.equal(items[2].text, 'Repet cursul 4');
});

test('buildOpOrder enforces smart anti-burnout sleep protection under 5h30m (330 min) unless explicitly overridden', () => {
  // 4h 30m sleep (270 min) + user picks ASSAULT_FOCUS -> protected BIVOUAC_RECOVERY with max 2 gentle items
  const res = buildOpOrder({ mode: 'ASSAULT_FOCUS', sleepMinutes: 270, note: 'învăț 8 ore, merg la sală și termin tot' }, null, NOW, () => 0.72);
  assert.equal(res.rewardGranted, true);
  assert.equal(res.state.order.mode, 'BIVOUAC_RECOVERY');
  assert.equal(res.state.order.requestedMode, 'ASSAULT_FOCUS');
  assert.equal(res.state.order.burnoutProtected, true);
  assert.equal(res.state.order.objectives.length, 2);
  assert.equal(res.state.lastReward.tier, 'RAR');
  assert.equal(res.state.lastReward.pts, 75);

  // Explicit override ("Știu, am examen mâine") allows ASSAULT_FOCUS without minting a second daily chest
  const res2 = buildOpOrder({ mode: 'ASSAULT_FOCUS', sleepMinutes: 270, forceOverride: true }, res.state, NOW + 5000, () => 0.95);
  assert.equal(res2.rewardGranted, false, 'daily chest awarded at most once per day');
  assert.equal(res2.state.order.mode, 'ASSAULT_FOCUS');
  assert.equal(res2.state.order.burnoutProtected, false);
});

test('rollDailyReward covers STANDARD (+50), RAR (+75), and EPIC (+90 + shield)', () => {
  assert.deepEqual(rollDailyReward(() => 0.1), { pts: 50, tier: 'STANDARD', shieldBonus: 0 });
  assert.deepEqual(rollDailyReward(() => 0.65), { pts: 75, tier: 'RAR', shieldBonus: 0 });
  assert.deepEqual(rollDailyReward(() => 0.92), { pts: 90, tier: 'EPIC', shieldBonus: 1 });
});

test('handleOpOrderStore end-to-end: GET, PUT, offline-tag (+20), progress (+15/+25), and forgetOpOrder', async () => {
  const s = memStorage();
  const req = (path, method = 'GET', body = null) => new Request('https://forja.test' + path, {
    method,
    headers: body ? { 'content-type': 'application/json' } : {},
    body: body ? JSON.stringify(body) : null,
  });

  const g0 = await (await handleOpOrderStore(req('/v2/op-order'), s, readJSON, NOW)).json();
  assert.equal(g0.order.mode, 'GARRISON_STEADY');

  const put1 = await (await handleOpOrderStore(req('/v2/op-order', 'PUT', {
    mode: 'LEAVE_DIPLOMATIC',
    eventText: '19:30 · Cină în oraș',
  }), s, readJSON, NOW)).json();
  assert.equal(put1.order.mode, 'LEAVE_DIPLOMATIC');
  assert.equal(put1.order.eventText, '19:30 · Cină în oraș');
  assert.equal(put1.rewardGranted, true);

  const tag1 = await (await handleOpOrderStore(req('/v2/op-order/offline-tag', 'POST', {
    label: '🏃 Mișcare',
  }), s, readJSON, NOW)).json();
  assert.equal(tag1.rewardGranted, true);
  assert.equal(tag1.bonusPts, 20);

  const tag2 = await (await handleOpOrderStore(req('/v2/op-order/offline-tag', 'POST', {
    label: '☕ În oraș',
  }), s, readJSON, NOW)).json();
  assert.equal(tag2.rewardGranted, false);
  assert.equal(tag2.bonusPts, 0);
  assert.equal(tag2.offlineTags[localDate(NOW)].label, '☕ În oraș');

  const patch = await (await handleOpOrderStore(req('/v2/op-order/progress', 'PATCH', {
    objectiveId: 'o1',
    done: true,
    actionDone: true,
  }), s, readJSON, NOW)).json();
  assert.equal(patch.order.objectives[0].done, true);
  assert.equal(patch.order.actionDone, true);
  assert.equal(patch.bonusPts, 40); // +15 objective + 25 action

  assert.equal(await forgetOpOrder(s), 1);
  assert.equal(await forgetOpOrder(s), 0);
});
