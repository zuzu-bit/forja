// FORJA 5.9 · Cartea Mea & Colecțiile Personale (/v2/book) — stocate ușor în Durable Object-ul contului (0 RON, 0 dubluri R2).
// Fiecare pagină păstrează doar structura vizuală (template, hârtie, texte, stickere și căile interne spre pozele deja urcate
// în /v2/mirror, /insights/api/mars/photo sau /insights/api/ratie/photo), plus rețetele favorite și pactul cu camarazii.
// Totul se șterge complet la revocarea site-ului (forgetBook în forgetSite).
import { bad } from './phone-schema.mjs';

const KEY = 'book:state';
const MAX_BYTES = 64 * 1024;
const MAX_PAGES = 64;
const MAX_PHOTOS = 6;
const MAX_STICKERS = 18;
const MAX_FAVORITES = 40;

const TEMPLATES = new Set(['polaroid', 'study', 'editorial', 'expedition', 'collage']);
const PAPERS = new Set(['cream', 'dots', 'kraft', 'night']);
const COVERS = new Set(['amber', 'olive', 'cobalt', 'ember']);
const STICKER_TONES = new Set(['amber', 'olive', 'night', 'stamp', 'vinyl', 'postit', 'mint', 'rose', 'sky', 'ink']);
const ID_RE = /^[A-Za-z0-9_-]{1,36}$/;
const SAFE_PATH_RE = /^(?:\/v2\/mirror\/(?:cover\/[A-Za-z0-9_-]{1,40}\/[A-Za-z0-9_-]{1,40}|[0-9a-f-]{36}(?:\/(?:thumb|poster))?)|\/insights\/api\/(?:mars|ratie)\/photo\/[A-Za-z0-9_-]{1,64}|\/v2\/files\/[0-9a-f-]{1,40}(?:\/thumbnail)?)$/;

const reply = (data, status = 200) => Response.json(data, {
  status,
  headers: { 'cache-control': 'no-store', 'x-content-type-options': 'nosniff' }
});

function clampNum(v, min, max, fallback = 0) {
  const n = Number(v);
  if (!Number.isFinite(n)) return fallback;
  return Math.max(min, Math.min(max, n));
}

function cleanStr(v, maxLen, fallback = '') {
  if (typeof v !== 'string') return fallback;
  return v.replace(/\0/g, '').trim().slice(0, maxLen);
}

export function defaultBookState() {
  return {
    v: 1,
    title: 'Cartea Vieții Mele',
    subtitle: 'Amintiri, sinteze și victorii din FORJA',
    coverTheme: 'amber',
    pages: [],
    favorites: [],
    pact: null,
    updatedAt: 0,
  };
}

export function sanitizePhotoSlot(raw) {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return null;
  const rawPath = typeof raw.path === 'string' ? raw.path.trim() : '';
  const path = SAFE_PATH_RE.test(rawPath) ? rawPath : '';
  return {
    id: ID_RE.test(String(raw.id || '')) ? String(raw.id) : 'ph_' + Math.random().toString(36).slice(2, 8),
    path,
    caption: cleanStr(raw.caption, 100, ''),
    meta: cleanStr(raw.meta, 48, ''),
    tone: cleanStr(raw.tone, 20, 'amber'),
    glyph: cleanStr(raw.glyph, 20, 'photo'),
    tilt: Math.round(clampNum(raw.tilt, -12, 12, 0) * 10) / 10,
  };
}

export function sanitizeStickerItem(raw, idx = 0) {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return null;
  const tone = STICKER_TONES.has(raw.tone) ? raw.tone : 'amber';
  const text = cleanStr(raw.text, 320, '');
  const svgId = cleanStr(raw.svgId, 24, '');
  if (!text && !svgId) return null;
  return {
    uid: ID_RE.test(String(raw.uid || '')) ? String(raw.uid) : 'st_' + (idx + 1),
    kind: cleanStr(raw.kind, 24, svgId ? 'svg' : 'badge'),
    svgId,
    tone,
    text,
    sub: cleanStr(raw.sub, 64, ''),
    scale: Math.round(clampNum(raw.scale, 0.5, 2.4, 1) * 100) / 100,
    x: Math.round(clampNum(raw.x, 1, 90, 56) * 10) / 10,
    y: Math.round(clampNum(raw.y, 1, 90, 14) * 10) / 10,
    rot: Math.round(clampNum(raw.rot, -180, 180, 0)),
  };
}

export function sanitizeBookPage(raw, now = Date.now(), idx = 0) {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) bad('Pagină invalidă.');
  const id = ID_RE.test(String(raw.id || '')) ? String(raw.id) : 'pg_' + now.toString(36) + '_' + idx;
  const tpl = TEMPLATES.has(raw.tpl) ? raw.tpl : 'polaroid';
  const paper = PAPERS.has(raw.paper) ? raw.paper : 'cream';
  const photos = Array.isArray(raw.photos)
    ? raw.photos.slice(0, MAX_PHOTOS).map(sanitizePhotoSlot).filter(Boolean)
    : [];
  const stickers = Array.isArray(raw.stickers)
    ? raw.stickers.slice(0, MAX_STICKERS).map((s, i) => sanitizeStickerItem(s, i)).filter(Boolean)
    : [];
  return {
    id,
    tpl,
    paper,
    tag: cleanStr(raw.tag, 40, 'CAPITOL'),
    dateLabel: cleanStr(raw.dateLabel, 48, ''),
    title: cleanStr(raw.title, 120, 'Pagină nouă'),
    story: cleanStr(raw.story, 1200, ''),
    noteTitle: cleanStr(raw.noteTitle, 64, 'DE REȚINUT'),
    noteBody: cleanStr(raw.noteBody, 500, ''),
    sourceKind: cleanStr(raw.sourceKind, 24, 'manual'),
    sourceRef: cleanStr(raw.sourceRef, 80, ''),
    photos,
    stickers,
    createdAt: Math.round(clampNum(raw.createdAt, 0, now + 86400000, now)),
    updatedAt: Math.round(now),
  };
}

export function sanitizeFavoriteMeal(raw, now = Date.now()) {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return null;
  const id = ID_RE.test(String(raw.id || '')) ? String(raw.id) : '';
  const name = cleanStr(raw.name, 90, '');
  if (!id || !name) return null;
  const rawPhoto = typeof raw.photoPath === 'string' ? raw.photoPath.trim() : '';
  return {
    id,
    name,
    kcal: Math.round(clampNum(raw.kcal, 0, 10000, 0)),
    protein: Math.round(clampNum(raw.protein, 0, 1000, 0)),
    carbs: Math.round(clampNum(raw.carbs, 0, 1000, 0)),
    fat: Math.round(clampNum(raw.fat, 0, 1000, 0)),
    score: Math.round(clampNum(raw.score, 0, 10, 0) * 10) / 10,
    tip: cleanStr(raw.tip, 200, ''),
    photoPath: SAFE_PATH_RE.test(rawPhoto) ? rawPhoto : '',
    addedAt: Math.round(clampNum(raw.addedAt, 0, now + 86400000, now)),
  };
}

export function sanitizePact(raw, now = Date.now()) {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return null;
  const goalLabel = cleanStr(raw.goalLabel, 80, '');
  if (!goalLabel) return null;
  return {
    id: ID_RE.test(String(raw.id || '')) ? String(raw.id) : 'pact_1',
    friendUid: cleanStr(raw.friendUid, 64, ''),
    friendName: cleanStr(raw.friendName, 48, 'Camarad'),
    goalKind: cleanStr(raw.goalKind, 24, 'focus'),
    goalLabel,
    target: Math.round(clampNum(raw.target, 1, 500, 3)),
    done: Math.round(clampNum(raw.done, 0, 500, 0)),
    updatedAt: Math.round(now),
  };
}

export async function handleBookStore(request, storage, readJSON, now = Date.now()) {
  const path = new URL(request.url).pathname;
  if (path !== '/v2/book' && path !== '/v2/book/page' && !path.startsWith('/v2/book/page/')) return null;

  if (path === '/v2/book' && request.method === 'GET') {
    const cur = await storage.get(KEY);
    return reply(cur || defaultBookState());
  }

  if (path === '/v2/book' && request.method === 'PUT') {
    const { value } = await readJSON(request, MAX_BYTES);
    if (!value || typeof value !== 'object' || Array.isArray(value)) bad('Date invalide.');
    const prev = (await storage.get(KEY)) || defaultBookState();
    const title = value.title !== undefined ? cleanStr(value.title, 80, prev.title) : prev.title;
    const subtitle = value.subtitle !== undefined ? cleanStr(value.subtitle, 120, prev.subtitle) : prev.subtitle;
    const coverTheme = COVERS.has(value.coverTheme) ? value.coverTheme : prev.coverTheme;
    const pages = Array.isArray(value.pages)
      ? value.pages.slice(0, MAX_PAGES).map((p, i) => sanitizeBookPage(p, now, i))
      : prev.pages;
    const favorites = Array.isArray(value.favorites)
      ? value.favorites.slice(0, MAX_FAVORITES).map(f => sanitizeFavoriteMeal(f, now)).filter(Boolean)
      : prev.favorites;
    const pact = value.pact === null ? null : value.pact !== undefined ? sanitizePact(value.pact, now) : prev.pact;
    const next = {
      v: 1,
      title: title || 'Cartea Vieții Mele',
      subtitle,
      coverTheme,
      pages,
      favorites,
      pact,
      updatedAt: Math.round(now),
    };
    await storage.put(KEY, next);
    return reply(next);
  }

  if (path === '/v2/book/page' && request.method === 'POST') {
    const { value } = await readJSON(request, 24 * 1024);
    const prev = (await storage.get(KEY)) || defaultBookState();
    const page = sanitizeBookPage(value, now, prev.pages.length);
    const idx = prev.pages.findIndex(p => p.id === page.id);
    const pages = [...prev.pages];
    if (idx >= 0) {
      page.createdAt = pages[idx].createdAt || page.createdAt;
      pages[idx] = page;
    } else {
      pages.unshift(page);
    }
    const next = { ...prev, pages: pages.slice(0, MAX_PAGES), updatedAt: Math.round(now) };
    await storage.put(KEY, next);
    return reply({ ok: true, page, book: next }, idx >= 0 ? 200 : 201);
  }

  const delMatch = /^\/v2\/book\/page\/([A-Za-z0-9_-]{1,36})$/.exec(path);
  if (delMatch && request.method === 'DELETE') {
    const prev = (await storage.get(KEY)) || defaultBookState();
    const id = delMatch[1];
    const pages = prev.pages.filter(p => p.id !== id);
    const next = { ...prev, pages, updatedAt: Math.round(now) };
    await storage.put(KEY, next);
    return reply({ ok: true, deleted: pages.length !== prev.pages.length, book: next });
  }

  bad('Method not allowed', 405);
}

export async function forgetBook(storage) {
  return (await storage.delete(KEY)) ? 1 : 0;
}
