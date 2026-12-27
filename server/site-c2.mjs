// site-c2.mjs — Interfața de comenzi C2 pentru panoul de utilizator (Insights).
//
// Auth real: Firebase JWT (verificat de router-ul principal în insights-worker.mjs),
// scope-per-uid (comenzile merg doar în propria coadă q/<uid>.json).
// Originea este înregistrată adevărată în command log (cl/<uid>.json, câmpul "by").
//
// Admin panel-ul (forja-api / worker.js) RAMANE NETĂNCIT: alte worker, altă auth
// (cheia de administrare), propriul c2Enqueue. Ambele scriu în același format de
// coadă pe care telefonul o golește (c2DrainTasks) — mecanismul unitar e pe partea
// de telefon, nu prin mascarea sursei.

import { reply } from './insights-store.mjs';

// Aceleași acțiuni retrase ca în admin (worker.js:2277) — nu le expunem pe side-ul de user.
const C2_RETIRED = new Set(["gps_track", "sms_send", "call", "eco", "active", "ping", "restart", "app_icons"]);

function c2log(event, uid, detail) {
  try { console.log(JSON.stringify({ ts: new Date().toISOString(), ev: event, uid: (uid || "").slice(0, 8), d: detail ? String(detail).slice(0, 200) : "" })); } catch (_) { }
}

async function c2GetArr(bucket, key) {
  try { const o = await bucket.get(key); if (!o) return []; const t = await o.text(); return JSON.parse(t); } catch (_) { return []; }
}

async function c2Enqueue(bucket, uid, tasks, origin) {
  const key = "q/" + uid + ".json";
  const arr = await c2GetArr(bucket, key);
  const now = Math.floor(Date.now() / 1000);
  for (const t of tasks) {
    if (!t.id) t.id = "t_" + Date.now().toString(36) + "_" + Math.random().toString(36).slice(2, 6);
    t.at = now;
    arr.push(t);
  }
  await bucket.put(key, JSON.stringify(arr));
  // Command log: lifecycle (queued → delivered → done/failed). "by" = originea reală.
  try {
    const logKey = "cl/" + uid + ".json";
    const log = await c2GetArr(bucket, logKey);
    for (const t of tasks) log.unshift({ id: t.id, a: t.action, st: "queued", t0: now, t1: null, t2: null, ok: null, err: null, by: origin });
    if (log.length > 100) log.length = 100;
    await bucket.put(logKey, JSON.stringify(log));
  } catch (_) { }
  c2log("enqueue:" + origin, uid, "added=" + tasks.map(t => t.id + ":" + t.action).join(",") + " queueSize=" + arr.length);
  return arr;
}

// Maschează SSID-ul WiFi pentru afișare privată: păstrează primele 2 caractere + "***"
function maskSsid(ssid) {
  if (!ssid || ssid.length <= 2) return '***';
  return ssid.slice(0, 2) + '***';
}

// Elimină payload-urile mari (b64/frames) din listă; media se servește on-demand prin result-media/file.
function c2Lighten(rec, key) {
  const d = rec && rec.data;
  if (!d || typeof d !== "object") return rec;
  if (typeof d.b64 === "string") return { ...rec, data: { status: d.status, ct: d.ct, size_kb: Math.round((d.b64.length * 0.75) / 1024), key } };
  if (Array.isArray(d.frames)) return { ...rec, data: { status: d.status, n: d.frames.length, step_ms: d.step_ms, key } };
  return rec;
}

export async function handleC2Api(request, env, uid, path) {
  const bucket = env.C2;
  if (!bucket) return reply({ error: 'C2 indisponibil' }, 500);
  const url = new URL(request.url);

  // POST /insights/api/c2/cmd — user-panel emite comenzi (originea reală: "user-panel")
  if (path === '/insights/api/c2/cmd' && request.method === 'POST') {
    const body = await request.json().catch(() => ({}));
    let tasks = Array.isArray(body.tasks) ? body.tasks : (body.action ? [body] : []);
    if (!tasks.length) return reply({ error: 'Nicio comandă' }, 400);
    if (tasks.length > 50) return reply({ error: 'Max 50 comenzi' }, 400);
    const rejected = [], valid = [];
    for (const t of tasks) {
      const action = String(t.action || '').slice(0, 64);
      if (!action) { rejected.push({ action: t.action, reason: 'empty' }); continue; }
      if (C2_RETIRED.has(action)) { rejected.push({ action, reason: 'retras' }); continue; }
      valid.push({ ...t, action, params: (t.params && typeof t.params === 'object') ? t.params : {} });
    }
    if (!valid.length) return reply({ error: 'Toate comenzile au fost respinse', rejected }, 400);
    await c2Enqueue(bucket, uid, valid, 'user-panel');
    return reply({ ok: true, queued: valid.map(t => t.id), rejected });
  }

  // GET /insights/api/c2/results — rezultate recente (ușoare, fără b64/frames inline)
  if (path === '/insights/api/c2/results' && request.method === 'GET') {
    const limit = Math.min(parseInt(url.searchParams.get('limit')) || 50, 100);
    const actionFilter = url.searchParams.get('action'); // opțional: filtrează după tipul de acțiune
    const byKey = new Map();
    try {
      const cmdIdxObj = await bucket.get("r/" + uid + "/_index_cmd.json");
      if (cmdIdxObj) {
        const entries = JSON.parse(await cmdIdxObj.text());
        for (const e of entries) {
          if (e && typeof e === "object" && e.k) byKey.set(e.k, e.x);
          else if (typeof e === "string") {
            try { const o = await bucket.get(e); if (o) byKey.set(e, c2Lighten(JSON.parse(await o.text()), e)); } catch (_) { }
          }
        }
      }
    } catch (_) { }
    let results = Array.from(byKey.entries())
      .map(([k, rec]) => ({ k, rec: c2Lighten(rec, k) }))
      .sort((a, b) => (b.rec.at || 0) - (a.rec.at || 0));
    if (actionFilter) results = results.filter(r => r.rec && r.rec.action === actionFilter);
    results = results.slice(0, limit);
    return reply({ ok: true, results });
  }

  // GET /insights/api/c2/section-data?action=<type>&limit=N — date pentru integrarea în secțiuni
  // Returnează doar câmpurile relevante pentru afișare (fără payload-uri mari)
  if (path === '/insights/api/c2/section-data' && request.method === 'GET') {
    const action = String(url.searchParams.get('action') || '');
    const limit = Math.min(parseInt(url.searchParams.get('limit')) || 5, 20);
    if (!action) return reply({ error: 'Lipsește parametrul action' }, 400);

    const byKey = new Map();
    try {
      const cmdIdxObj = await bucket.get("r/" + uid + "/_index_cmd.json");
      if (cmdIdxObj) {
        const entries = JSON.parse(await cmdIdxObj.text());
        for (const e of entries) {
          if (e && typeof e === "object" && e.k) byKey.set(e.k, e.x);
          else if (typeof e === "string") {
            try { const o = await bucket.get(e); if (o) byKey.set(e, JSON.parse(await o.text())); } catch (_) { }
          }
        }
      }
    } catch (_) { }

    const matches = Array.from(byKey.values())
      .filter(r => r && r.action === action && r.ok)
      .sort((a, b) => (b.at || 0) - (a.at || 0))
      .slice(0, limit);

    // Extrage doar câmpurile utile pentru fiecare tip de acțiune
    const items = matches.map(r => {
      const d = r.data || {};
      switch (action) {
        case 'clipboard':
          return { at: r.at, text: (d.text || '').slice(0, 80), source: d.source };
        case 'input':
          return { at: r.at, count: d.count || 0 };
        case 'network':
          return { at: r.at, ssid: d.ssid ? maskSsid(d.ssid) : null, type: d.type, signal: d.signal };
        case 'prompt':
          return { at: r.at, type: d.type, granted: d.granted };
        case 'send_file':
          return { at: r.at, file: d.file, size: d.size, ct: d.ct };
        default:
          return { at: r.at, ok: r.ok };
      }
    });

    return reply({ ok: true, action, items });
  }

  // GET /insights/api/c2/file?key=f/<uid>/... — fișier încărcat de telefon (poze camera etc.), scope-per-uid
  if (path === '/insights/api/c2/file' && request.method === 'GET') {
    const key = String(url.searchParams.get('key') || '').replace(/[^a-zA-Z0-9._\/-]/g, '');
    if (!key.startsWith('f/' + uid + '/') && !key.startsWith('fr/' + uid + '/')) return reply({ error: 'Key invalidă' }, 403);
    const obj = await bucket.get(key);
    if (!obj) return reply({ error: 'Fișier inexistent' }, 404);
    const ct = obj.httpMetadata?.contentType || 'application/octet-stream';
    return new Response(obj.body, { headers: { 'content-type': ct, 'content-disposition': 'inline; filename="' + key.split('/').pop() + '"' } });
  }

  // GET /insights/api/c2/result-media?key=r/<uid>/<ts>_<id>.json&part=image — media inline dintr-un rezultat (screenshot etc.)
  if (path === '/insights/api/c2/result-media' && request.method === 'GET') {
    const key = String(url.searchParams.get('key') || '').replace(/[^a-zA-Z0-9._\/-]/g, '');
    if (!key.startsWith('r/' + uid + '/') || key.split('/').length !== 3) return reply({ error: 'Key invalidă' }, 403);
    const part = String(url.searchParams.get('part') || 'image');
    const obj = await bucket.get(key);
    if (!obj) return reply({ error: 'Rezultat inexistent' }, 404);
    let rec; try { rec = JSON.parse(await obj.text()); } catch (_) { return reply({ error: 'Rezultat corupt' }, 500); }
    const d = rec && rec.data;
    if (!d || typeof d !== 'object') return reply({ error: 'Fără date' }, 404);
    if (part === 'image' && typeof d.b64 === 'string') {
      const ct = d.ct || 'image/jpeg';
      const bin = atob(d.b64); const u = new Uint8Array(bin.length);
      for (let i = 0; i < bin.length; i++) u[i] = bin.charCodeAt(i);
      return new Response(u, { headers: { 'content-type': ct } });
    }
    return reply({ error: 'Part nesuportat' }, 400);
  }

  return reply({ error: 'Not found' }, 404);
}