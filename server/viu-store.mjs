// FORJA Viu — starea ușoară de progresie, echipare mascotă și recorduri Arena, păstrată în Durable Object-ul contului.
// Datele reale (mișcare, somn, hartă, concentrare) rămân sursa de adevăr; aici stau doar preferințele și progresul interactiv
// (≤ 16 KB JSON), șterse complet la revocarea site-ului (forgetSite).
import { bad } from './phone-schema.mjs';

const KEY = 'viu:state';
const MAX_BYTES = 16 * 1024;
const HATS = new Set(['helmet', 'scout', 'shades', 'headband', 'crown', 'halo']);
const AURAS = new Set(['ember', 'emerald', 'night', 'solar']);
const SLOTS = new Set(['HEAD', 'EYES', 'TORSO', 'BELT', 'FEET', 'BACK', 'CHEST']);
const GEAR_RE = /^[a-z0-9_]{1,32}$/;
const ID_RE = /^[a-z0-9_:-]{1,48}$/;
const DAY_RE = /^\d{4}-\d{2}-\d{2}$/;
const reply = (data, status = 200) => Response.json(data, { status, headers: { 'cache-control': 'no-store', 'x-content-type-options': 'nosniff' } });

export function defaultViuState() {
  return {
    v: 1,
    bonusXp: 0,
    hat: 'helmet',
    aura: 'ember',
    sfx: true,
    fog: false,
    shields: 0,
    claims: {},
    unlocked: ['helmet', 'ember'],
    scores: { forge: 0, geo: 0, forest: 0, breath: 0 },
    daily: {},
    checkins: [],
    updatedAt: 0,
  };
}

function clampInt(v, min, max, fallback = 0) {
  const n = Number(v);
  if (!Number.isFinite(n)) return fallback;
  return Math.max(min, Math.min(max, Math.round(n)));
}

export function sanitizeSoldier(raw) {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return null;
  const equipped = {};
  if (raw.equipped && typeof raw.equipped === 'object' && !Array.isArray(raw.equipped)) {
    for (const [slot, id] of Object.entries(raw.equipped)) {
      if (SLOTS.has(slot) && typeof id === 'string' && GEAR_RE.test(id)) equipped[slot] = id;
    }
  }
  const rankName = typeof raw.rankName === 'string' ? raw.rankName.trim().slice(0, 32) : '';
  return {
    earned: clampInt(raw.earned, 0, 2000000, 0),
    balance: clampInt(raw.balance, 0, 2000000, 0),
    rankIndex: clampInt(raw.rankIndex, 0, 13, 0),
    ...(rankName ? { rankName } : {}),
    streak: clampInt(raw.streak, 0, 10000, 0),
    equipped,
  };
}

export function sanitizeViuState(raw, now = Date.now()) {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) bad('Date invalide.');
  const base = defaultViuState();
  const hat = typeof raw.hat === 'string' && HATS.has(raw.hat) ? raw.hat : base.hat;
  const aura = typeof raw.aura === 'string' && AURAS.has(raw.aura) ? raw.aura : base.aura;
  const claims = {};
  if (raw.claims && typeof raw.claims === 'object' && !Array.isArray(raw.claims)) {
    for (const [k, v] of Object.entries(raw.claims).slice(0, 120)) {
      if (ID_RE.test(k) && v) claims[k] = typeof v === 'number' && Number.isFinite(v) ? Math.round(v) : 1;
    }
  }
  const unlocked = new Set(['helmet', 'ember']);
  if (Array.isArray(raw.unlocked)) {
    for (const u of raw.unlocked.slice(0, 48)) if (typeof u === 'string' && ID_RE.test(u)) unlocked.add(u);
  }
  const scores = { ...base.scores };
  if (raw.scores && typeof raw.scores === 'object' && !Array.isArray(raw.scores)) {
    for (const k of Object.keys(scores)) scores[k] = clampInt(raw.scores[k], 0, 1000000, 0);
  }
  const daily = {};
  if (raw.daily && typeof raw.daily === 'object' && !Array.isArray(raw.daily)) {
    for (const [k, v] of Object.entries(raw.daily).slice(0, 60)) {
      if (ID_RE.test(k) && (typeof v === 'number' || typeof v === 'boolean')) daily[k] = typeof v === 'boolean' ? v : clampInt(v, 0, 100000, 0);
    }
  }
  const checkins = [];
  if (Array.isArray(raw.checkins)) {
    const seen = new Set();
    for (const d of raw.checkins) {
      if (typeof d === 'string' && DAY_RE.test(d) && !seen.has(d)) { seen.add(d); checkins.push(d); }
    }
    checkins.sort();
  }
  const soldier = sanitizeSoldier(raw.soldier);
  return {
    v: 1,
    bonusXp: clampInt(raw.bonusXp, 0, 2000000, 0),
    hat,
    aura,
    sfx: raw.sfx !== false,
    fog: raw.fog === true,
    shields: clampInt(raw.shields, 0, 10, 0),
    claims,
    unlocked: [...unlocked],
    scores,
    daily,
    checkins: checkins.slice(-120),
    ...(soldier ? { soldier } : {}),
    updatedAt: Math.max(0, Math.round(now)),
  };
}

export async function handleViuStore(request, storage, readJSON, now = Date.now()) {
  const path = new URL(request.url).pathname;
  if (path !== '/v2/viu/state') return null;
  if (request.method === 'GET') {
    const cur = await storage.get(KEY);
    return reply(cur || defaultViuState());
  }
  if (request.method === 'PUT') {
    const { value } = await readJSON(request, MAX_BYTES);
    const prev = (await storage.get(KEY)) || defaultViuState();
    if (value && typeof value === 'object' && value.soldierOnly === true) {
      const s = sanitizeSoldier(value.soldier);
      if (!s) bad('Date invalide.');
      if (prev.soldier) s.earned = Math.max(prev.soldier.earned || 0, s.earned);
      const merged = { ...prev, soldier: s, updatedAt: Math.max(0, Math.round(now)) };
      await storage.put(KEY, merged);
      return reply(merged);
    }
    const next = sanitizeViuState(value, now);
    // Păstrăm cel mai mare record și cel mai mare XP cumulat dacă două ferestre scriu aproape simultan.
    next.bonusXp = Math.max(prev.bonusXp || 0, next.bonusXp);
    for (const k of Object.keys(next.scores)) next.scores[k] = Math.max(prev.scores?.[k] || 0, next.scores[k]);
    const mergedUnlocked = new Set([...(prev.unlocked || []), ...next.unlocked]);
    next.unlocked = [...mergedUnlocked].slice(0, 48);
    const mergedDays = new Set([...(prev.checkins || []), ...next.checkins]);
    next.checkins = [...mergedDays].sort().slice(-120);
    if (prev.soldier || next.soldier) {
      const ps = prev.soldier, ns = next.soldier;
      next.soldier = ns ? { ...ns, earned: Math.max(ps?.earned || 0, ns.earned || 0), equipped: Object.keys(ns.equipped || {}).length ? ns.equipped : (ps?.equipped || {}) } : ps;
    }
    await storage.put(KEY, next);
    return reply(next);
  }
  bad('Method not allowed', 405);
}

export async function forgetViu(storage) {
  return (await storage.delete(KEY)) ? 1 : 0;
}
