// FORJA 5.7 — „Filmul zilei & Planul de mâine cu Casca” (DailyOpOrder):
//  · GET  /v2/op-order              — planul curent, etichetele ferestrelor offline, cuferele revendicate și rezumatul orelor de ecran din DO;
//  · PUT  /v2/op-order              — salvează planul ales (cu protecție anti-epuizare sub 5h 30m somn + cufăr zilnic variabil +50 / +75 / +90 pct);
//  · POST /v2/op-order/offline-tag  — marchează ce făceai în orele fără telefon (+20 pct o singură dată pe zi);
//  · PATCH /v2/op-order/progress    — bifează un obiectiv (+15 pct), confirmă acțiunea de pe telefon (+25 pct) sau schimbă modul rapid de pe telefon.
// Zero citiri Firestore (stă în Durable Object-ul contului, ≤ 16 KB JSON, șters complet la forgetSite).
import { bad } from './phone-schema.mjs';
import { usageDays } from './site-store.mjs';
import { localDate, offsetAt, DAY } from './site-time.mjs';

const KEY = 'op-order:state';
const MAX_BYTES = 16 * 1024;
const DAY_RE = /^\d{4}-\d{2}-\d{2}$/;
const OBJ_ID_RE = /^[a-z0-9_-]{1,24}$/;
export const OP_MODES = Object.freeze(['ASSAULT_FOCUS', 'GARRISON_STEADY', 'BIVOUAC_RECOVERY', 'LEAVE_DIPLOMATIC']);
const MODE_SET = new Set(OP_MODES);

const reply = (data, status = 200) => Response.json(data, {
  status,
  headers: { 'cache-control': 'no-store', 'x-content-type-options': 'nosniff' },
});

function cleanStr(v, max = 140) {
  if (typeof v !== 'string') return '';
  return v.replace(/[\u0000-\u001f\u007f]/g, ' ').replace(/\s+/g, ' ').trim().slice(0, max);
}

function clampInt(v, min, max, fallback = 0) {
  const n = Number(v);
  if (!Number.isFinite(n)) return fallback;
  return Math.max(min, Math.min(max, Math.round(n)));
}

export function defaultObjectivesFor(mode, burnoutProtected = false) {
  if (mode === 'ASSAULT_FOCUS') {
    if (burnoutProtected) {
      return [
        { id: 'o1', text: '1 minut de respirație calmă dimineața', done: false },
        { id: 'o2', text: 'Cel mai important lucru (fără grabă)', done: false },
      ];
    }
    return [
      { id: 'o1', text: 'Termină obiectivul principal nr. 1', done: false },
      { id: 'o2', text: 'Rezolvă partea practică / exercițiile', done: false },
      { id: 'o3', text: 'Recapitulare scurtă fără telefon', done: false },
    ];
  }
  if (mode === 'BIVOUAC_RECOVERY') {
    return [
      { id: 'o1', text: '1 minut de respirație ghidată', done: false },
      { id: 'o2', text: 'Stingerea mai devreme diseară', done: false },
    ];
  }
  if (mode === 'LEAVE_DIPLOMATIC') {
    return [
      { id: 'o1', text: 'Închide treaba cu 90 min înainte de ieșire', done: false },
    ];
  }
  return [
    { id: 'o1', text: 'Blocul principal de dimineață', done: false },
    { id: 'o2', text: '20 min mișcare sau plimbare', done: false },
  ];
}

/** Extrage 1–3 obiective scurte și bifabile dintr-un gând scris pe o linie (fără latență AI, 100% determinist). */
export function parseObjectivesFromNote(note, mode, burnoutProtected = false) {
  const clean = cleanStr(note, 200);
  if (!clean) return defaultObjectivesFor(mode, burnoutProtected);
  const stripped = clean
    .replace(/^(?:mâine|maine|azi)\s+(?:vreau\s+să|vreau\s+sa|am\s+de|trebuie\s+să|trebuie\s+sa|aș\s+vrea\s+să)\s+/i, '')
    .trim();
  const rawParts = stripped
    .split(/(?:\s*[,;+]\s*|\s+(?:și\s+să|si\s+sa|și|si)\s+)/i)
    .map(p => cleanStr(p, 72))
    .filter(p => p.length >= 3);
  const cap = burnoutProtected ? 2 : 3;
  if (!rawParts.length) return defaultObjectivesFor(mode, burnoutProtected);
  const list = rawParts.slice(0, cap).map((p, idx) => ({
    id: 'o' + (idx + 1),
    text: p.charAt(0).toUpperCase() + p.slice(1),
    done: false,
  }));
  if (burnoutProtected && list.length === 1) {
    list.unshift({ id: 'o0', text: '1 minut de respirație calmă dimineața', done: false });
  }
  return list.slice(0, cap);
}

/** Cufăr zilnic variabil (Variable Ratio Reinforcement): +50 STANDARD (60%), +75 RAR (28%), +90 EPIC + 1 scut (12%). */
export function rollDailyReward(rand = Math.random) {
  const r = Number(rand());
  if (r >= 0.88) return { pts: 90, tier: 'EPIC', shieldBonus: 1 };
  if (r >= 0.60) return { pts: 75, tier: 'RAR', shieldBonus: 0 };
  return { pts: 50, tier: 'STANDARD', shieldBonus: 0 };
}

/** Rezumatul orelor de ecran din DO pentru Pasul 1 („Filmul zilei”): aplicația de vârf, ora vulnerabilă și fereastra offline ≥ 2h. */
export function extractDayUsage(usage, now = Date.now()) {
  const today = localDate(now);
  const days = Array.isArray(usage?.days) ? usage.days : [];
  const todayRow = days.find(d => d?.date === today) || null;
  const row = (todayRow && (todayRow.totalMin > 0 || (todayRow.apps || []).length > 0))
    ? todayRow
    : (days[0] || null);
  if (!row) return null;

  const otherApps = (Array.isArray(row.apps) ? row.apps : []).filter(a => !a.self && (a.minutes || 0) > 0);
  const topApp = otherApps[0]
    ? { label: cleanStr(otherApps[0].label, 60) || otherApps[0].pkg, pkg: cleanStr(otherApps[0].pkg, 120), minutes: clampInt(otherApps[0].minutes, 0, 1440), opens: clampInt(otherApps[0].opens, 0, 1000) }
    : null;

  const hours = Array.isArray(row.hours) && row.hours.length === 24 ? row.hours : null;
  let peakHour = null, peakMin = 0;
  if (hours) {
    for (let h = 6; h <= 23; h++) {
      const m = Number(hours[h]) || 0;
      if (m > peakMin) { peakMin = m; peakHour = h; }
    }
    if (peakMin < 5) { peakHour = null; peakMin = 0; }
  }

  let offlineWindow = null;
  if (hours) {
    const localHour = new Date(now + offsetAt(now)).getUTCHours();
    const endHour = row.date === today ? Math.min(21, Math.max(10, localHour)) : 21;
    let bestStart = -1, bestLen = 0, curStart = -1, curLen = 0;
    for (let h = 8; h < endHour; h++) {
      if ((Number(hours[h]) || 0) <= 2) {
        if (curStart < 0) curStart = h;
        curLen++;
        if (curLen > bestLen) { bestLen = curLen; bestStart = curStart; }
      } else {
        curStart = -1; curLen = 0;
      }
    }
    if (bestLen >= 2 && bestStart >= 8) {
      offlineWindow = { fromHour: bestStart, toHour: bestStart + bestLen, hours: bestLen };
    }
  }

  return {
    date: row.date,
    totalMin: clampInt(row.totalMin, 0, 1440),
    forjaMin: clampInt(row.forjaMin, 0, 1440),
    topApp,
    peakHour,
    peakMin,
    offlineWindow,
  };
}

export function defaultOpOrder(opDate) {
  return {
    v: 1,
    opDate,
    mode: 'GARRISON_STEADY',
    requestedMode: 'GARRISON_STEADY',
    burnoutProtected: false,
    sleepMinutes: 0,
    eventText: '19:00 · Întâlnire în oraș',
    note: '',
    vulnerableHour: 14,
    objectives: defaultObjectivesFor('GARRISON_STEADY', false),
    actionDone: false,
    updatedAt: 0,
  };
}

export function defaultOpOrderState(now = Date.now()) {
  const today = localDate(now);
  return {
    v: 1,
    order: defaultOpOrder(today),
    offlineTags: {},
    claims: {},
    rewards: [],
    lastReward: null,
    updatedAt: 0,
  };
}

function pruneMapByDay(obj, maxEntries = 30) {
  if (!obj || typeof obj !== 'object' || Array.isArray(obj)) return {};
  const entries = Object.entries(obj).sort((a, b) => (a[0] < b[0] ? -1 : 1)).slice(-maxEntries);
  return Object.fromEntries(entries);
}

/** Construiește și validează un ordin nou; aplică protecția anti-burnout sub 5h 30m somn (330 min) dacă nu e forțat explicit. */
export function buildOpOrder(raw, prevState, now = Date.now(), rand = Math.random) {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) bad('Plan invalid.');
  const base = prevState || defaultOpOrderState(now);
  const today = localDate(now);
  const tomorrow = localDate(now + DAY);
  const requestedMode = MODE_SET.has(raw.mode) ? raw.mode : 'GARRISON_STEADY';
  const opDate = typeof raw.opDate === 'string' && DAY_RE.test(raw.opDate)
    ? raw.opDate
    : (raw.forToday === true ? today : tomorrow);

  const sleepMinutes = clampInt(raw.sleepMinutes, 0, 1440, 0);
  const readiness = clampInt(raw.readiness, 0, 100, 0);
  const forceOverride = raw.forceOverride === true;
  const lowSleep = (sleepMinutes > 0 && sleepMinutes < 330) || (readiness > 0 && readiness < 45 && sleepMinutes < 360 && sleepMinutes > 0);
  const burnoutProtected = requestedMode === 'ASSAULT_FOCUS' && lowSleep && !forceOverride;
  const effectiveMode = burnoutProtected ? 'BIVOUAC_RECOVERY' : requestedMode;

  const note = cleanStr(raw.note, 180);
  const eventText = cleanStr(raw.eventText, 80) || '19:00 · Întâlnire în oraș';
  const vulnerableHour = raw.vulnerableHour === null || raw.vulnerableHour === undefined
    ? 14
    : clampInt(raw.vulnerableHour, 0, 23, 14);

  let objectives;
  if (Array.isArray(raw.objectives) && raw.objectives.length > 0 && !note) {
    const cap = burnoutProtected ? 2 : 3;
    objectives = raw.objectives.slice(0, cap).map((o, idx) => ({
      id: typeof o?.id === 'string' && OBJ_ID_RE.test(o.id) ? o.id : 'o' + (idx + 1),
      text: cleanStr(o?.text, 80) || ('Obiectiv ' + (idx + 1)),
      done: o?.done === true,
    }));
  } else {
    objectives = parseObjectivesFromNote(note, effectiveMode, burnoutProtected);
  }

  const order = {
    v: 1,
    opDate,
    sentDate: today,
    mode: effectiveMode,
    requestedMode,
    burnoutProtected,
    sleepMinutes,
    eventText,
    note,
    vulnerableHour,
    objectives,
    actionDone: raw.actionDone === true,
    updatedAt: Math.round(now),
  };

  const claims = { ...(base.claims || {}) };
  const rewards = Array.isArray(base.rewards) ? [...base.rewards] : [];
  const claimId = 'plan:' + today;
  let rewardGranted = false;
  let lastReward = base.lastReward || null;
  if (!claims[claimId]) {
    const rolled = rollDailyReward(rand);
    claims[claimId] = Math.round(now);
    lastReward = { id: claimId, kind: 'plan', pts: rolled.pts, tier: rolled.tier, shieldBonus: rolled.shieldBonus, at: Math.round(now) };
    rewards.push(lastReward);
    rewardGranted = true;
  }

  const nextState = {
    v: 1,
    order,
    offlineTags: pruneMapByDay(base.offlineTags, 30),
    claims: pruneMapByDay(claims, 120),
    rewards: rewards.slice(-40),
    lastReward,
    updatedAt: Math.round(now),
  };

  return { state: nextState, rewardGranted };
}

export async function handleOpOrderStore(request, storage, readJSON, now = Date.now()) {
  const path = new URL(request.url).pathname;
  if (path !== '/v2/op-order' && path !== '/v2/op-order/offline-tag' && path !== '/v2/op-order/progress') return null;

  const cur = (await storage.get(KEY)) || defaultOpOrderState(now);
  const withUsage = async (st, extra = {}) => {
    let dayUsage = null;
    try { dayUsage = extractDayUsage(await usageDays(storage, 2, now), now); } catch { dayUsage = null; }
    return { ...st, ...extra, dayUsage };
  };

  if (path === '/v2/op-order' && request.method === 'GET') {
    return reply(await withUsage(cur));
  }

  if (path === '/v2/op-order' && request.method === 'PUT') {
    const { value } = await readJSON(request, MAX_BYTES);
    const { state, rewardGranted } = buildOpOrder(value, cur, now);
    await storage.put(KEY, state);
    return reply(await withUsage(state, { rewardGranted }));
  }

  if (path === '/v2/op-order/offline-tag' && request.method === 'POST') {
    const { value } = await readJSON(request, 2048);
    if (!value || typeof value !== 'object') bad('Etichetă invalidă.');
    const label = cleanStr(value.label, 60);
    if (!label) bad('Alege o activitate.');
    const today = localDate(now);
    const date = typeof value.date === 'string' && DAY_RE.test(value.date) ? value.date : today;
    const claimId = 'offline:' + date;
    const claims = { ...(cur.claims || {}) };
    const rewards = Array.isArray(cur.rewards) ? [...cur.rewards] : [];
    let rewardGranted = false;
    if (!claims[claimId]) {
      claims[claimId] = Math.round(now);
      rewards.push({ id: claimId, kind: 'offline', pts: 20, tier: 'STANDARD', shieldBonus: 0, at: Math.round(now) });
      rewardGranted = true;
    }
    const offlineTags = pruneMapByDay({
      ...(cur.offlineTags || {}),
      [date]: { id: claimId, label, pts: 20, at: Math.round(now) },
    }, 30);
    const next = {
      ...cur,
      offlineTags,
      claims: pruneMapByDay(claims, 120),
      rewards: rewards.slice(-40),
      updatedAt: Math.round(now),
    };
    await storage.put(KEY, next);
    return reply(await withUsage(next, { rewardGranted, bonusPts: rewardGranted ? 20 : 0 }));
  }

  if (path === '/v2/op-order/progress' && request.method === 'PATCH') {
    const { value } = await readJSON(request, 4096);
    if (!value || typeof value !== 'object') bad('Progres invalid.');
    const order = { ...(cur.order || defaultOpOrder(localDate(now))) };
    const claims = { ...(cur.claims || {}) };
    const rewards = Array.isArray(cur.rewards) ? [...cur.rewards] : [];
    let bonusPts = 0;

    if (typeof value.mode === 'string' && MODE_SET.has(value.mode)) {
      order.mode = value.mode;
      order.requestedMode = value.mode;
      order.burnoutProtected = false;
      order.opDate = typeof value.opDate === 'string' && DAY_RE.test(value.opDate) ? value.opDate : localDate(now);
      if (value.resetObjectives === true) {
        order.objectives = defaultObjectivesFor(value.mode, false);
        order.actionDone = false;
      }
    }
    if (typeof value.eventText === 'string') {
      order.eventText = cleanStr(value.eventText, 80) || order.eventText;
    }
    if (typeof value.objectiveId === 'string' && OBJ_ID_RE.test(value.objectiveId)) {
      const done = value.done !== false;
      order.objectives = (Array.isArray(order.objectives) ? order.objectives : []).map(o =>
        o.id === value.objectiveId ? { ...o, done } : o
      );
      const cid = `obj:${order.opDate}:${value.objectiveId}`;
      if (done && !claims[cid]) {
        claims[cid] = Math.round(now);
        rewards.push({ id: cid, kind: 'objective', pts: 15, tier: 'STANDARD', shieldBonus: 0, at: Math.round(now) });
        bonusPts += 15;
      }
    }
    if (typeof value.actionDone === 'boolean') {
      order.actionDone = value.actionDone;
      const cid = `act:${order.opDate}`;
      if (value.actionDone && !claims[cid]) {
        claims[cid] = Math.round(now);
        rewards.push({ id: cid, kind: 'action', pts: 25, tier: 'STANDARD', shieldBonus: 0, at: Math.round(now) });
        bonusPts += 25;
      }
    }
    order.updatedAt = Math.round(now);
    const next = {
      ...cur,
      order,
      claims: pruneMapByDay(claims, 120),
      rewards: rewards.slice(-40),
      updatedAt: Math.round(now),
    };
    await storage.put(KEY, next);
    return reply(await withUsage(next, { bonusPts }));
  }

  bad('Method not allowed', 405);
}

export async function forgetOpOrder(storage) {
  return (await storage.delete(KEY)) ? 1 : 0;
}
