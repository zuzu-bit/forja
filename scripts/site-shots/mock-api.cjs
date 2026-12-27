// Stateful mock of every endpoint the 4.4 site calls, answered from a fixture profile (fixture.cjs), exactly as
// DESIGN-4.4.md §3.2 / §3.4 specify: Firebase auth (signInWithPassword, sendOobCode, securetoken), /insights/api/{azi,cerc,
// somn,somn/<id>,somn/<id>/chunk/<i>,ratie,mars,muzica,paza,inventar,cont,intake}, /v2/social/{state,explore/state,
// explore/places/<id>,contacts/discovery}, /v2/recovery/devices[/<id>[/command|/extend|/grant]], /v2/files[/<id>[/thumbnail]].
// One instance per page, so every captured view starts from the same data. Unknown routes answer 404 {"error":"UNMOCKED …"}
// and are listed in the run report. `fail` (array of path prefixes) makes those routes answer 500, for error states.

const NO_STORE = {'content-type': 'application/json', 'cache-control': 'no-store'};
const json = (data, status = 200) => ({status, headers: NO_STORE, body: JSON.stringify(data)});
const bytes = (body, contentType, status = 200) => ({status, headers: {'content-type': contentType, 'cache-control': 'no-store'}, body});
const fc = features => ({type: 'FeatureCollection', features});

function fakeJwt(now, uid) {
  const b64 = v => Buffer.from(JSON.stringify(v)).toString('base64url');
  return [b64({alg: 'RS256', kid: 'local-harness', typ: 'JWT'}), b64({iss: 'https://securetoken.google.com/forja-65093', aud: 'forja-65093', sub: uid, iat: Math.floor(now / 1000), exp: Math.floor(now / 1000) + 3600, email: 'lana@example.test'}), 'local-harness-signature'].join('.');
}

function createApi(fixture, assets, {fail = []} = {}) {
  const f = fixture, calls = [], unmocked = [];
  const uid = f.azi.me.uid;
  // Ceasul paginii pornește de la fixture.now și curge; serverul simulat folosește același ceas.
  const t0 = Date.now(), pageNow = () => f.now + (Date.now() - t0);
  const blob = key => {
    const b = f.blobs[key];
    if (!b) return null;
    if (b.scene) return bytes(assets.scene(b.scene), 'image/png');
    if (b.text !== undefined) return bytes(Buffer.from(b.text, 'utf8'), 'text/plain; charset=utf-8');
    if (b.pdf) return bytes(assets.pdf(b.pdf), 'application/pdf');
    if (b.audio) return bytes(assets.audio(), 'audio/mp4');
    return null;
  };
  const device = did => f.devices.find(d => d.id === did);
  const PAGE = 200;

  async function handle({method, url, body}) {
    const u = new URL(url), path = u.pathname, q = u.searchParams;
    let data = {};
    if (body && body.length) { try { data = JSON.parse(body.toString('utf8')); } catch { data = Object.fromEntries(new URLSearchParams(body.toString('utf8'))); } }
    calls.push({method, path: path + (u.search || '')});
    if (fail.some(p => path.startsWith(p))) return json({error: 'Serverul nu răspunde acum.'}, 500);

    // ——— Firebase Auth ———
    if (u.hostname === 'identitytoolkit.googleapis.com') {
      if (path.endsWith(':sendOobCode')) return json({kind: 'identitytoolkit#GetOobConfirmationCodeResponse', email: data.email});
      if (path.endsWith(':signInWithPassword')) {
        if (data.password === 'gresit') return json({error: {code: 400, message: 'INVALID_LOGIN_CREDENTIALS'}}, 400);
        return json({kind: 'identitytoolkit#VerifyPasswordResponse', localId: uid, email: data.email || 'lana@example.test', displayName: '', idToken: fakeJwt(f.now, uid), registered: true, refreshToken: 'local-harness-refresh', expiresIn: '3600'});
      }
    }
    if (u.hostname === 'securetoken.googleapis.com') {
      if (data.refresh_token === 'revoked-refresh') return json({error: {code: 400, message: 'TOKEN_EXPIRED'}}, 400);
      if (data.refresh_token === 'busy-refresh') return json({error: {code: 429, message: 'TOO_MANY_ATTEMPTS_TRY_LATER'}}, 429);
      return json({id_token: fakeJwt(f.now, uid), refresh_token: 'local-harness-refresh', expires_in: '3600', token_type: 'Bearer', user_id: uid});
    }

    // ——— §3.2 site read API ———
    if (method === 'GET') {
      if (path === '/insights/api/azi') return json(f.azi);
      if (path === '/insights/api/cerc') return json(f.cerc);
      if (path === '/insights/api/somn') { const days = Number(q.get('days') || 14), from = f.now - days * 86400000; return json({nights: f.somn.nights.filter(n => n.startAt >= from - 86400000), live: f.somn.live || null, days, timeline: f.somn.timeline !== false}); }
      let m = /^\/insights\/api\/somn\/([A-Za-z0-9_-]+)$/.exec(path);
      if (m) return f.somnDetail[m[1]] ? json(f.somnDetail[m[1]]) : json({error: 'Înregistrarea nu mai există.'}, 404);
      m = /^\/insights\/api\/somn\/([A-Za-z0-9_-]+)\/chunk\/(\d+)$/.exec(path);
      if (m) return blob('chunk:' + m[1] + ':' + m[2]) || json({error: 'Înregistrarea a expirat.'}, 404);
      if (path === '/insights/api/ratie') return json(f.ratie);
      if (path === '/insights/api/mars') return json(f.mars);
      if (path === '/insights/api/muzica') return json(f.muzica);
      if (path === '/insights/api/paza') return json(f.pazaDays ? f.pazaDays(Number(q.get('days') || 7)) : f.paza);
      if (path === '/insights/api/concentrare') return json(f.concentrare || {});
      if (path === '/insights/api/inventar') return json(f.inventar);
      if (path === '/insights/api/cont') return json(f.cont);
    }
    if (path === '/insights/api/intake') {
      if (method === 'POST') { if (data.revision !== undefined && data.revision !== f.intake.revision) return json({error: 'Setarea s-a schimbat. Reîncearcă.'}, 409); f.intake = {accepting: !!data.accepting, revision: f.intake.revision + 1}; f.cont.intake = {paused: !f.intake.accepting}; }
      return json(f.intake);
    }

    // ——— Explorarea (SocialGraph, existentă) ———
    if (path === '/v2/social/explore/state' && method === 'GET') {
      const since = Number(q.get('since') || 0);
      if (since && since === f.explore.updated_at) return json({unchanged: true, updated_at: f.explore.updated_at});
      const all = f.explore.features, cursor = q.get('cursor');
      const start = cursor ? all.findIndex(c => c.properties.id === cursor) + 1 : 0;
      const page = all.slice(start, start + PAGE);
      return json({owner: f.explore.owner, grid_m: f.explore.grid_m, cells: fc(page), places: f.explore.places, next_cursor: start + PAGE < all.length ? page.at(-1).properties.id : null, updated_at: f.explore.updated_at});
    }
    let m = /^\/v2\/social\/explore\/places\/([A-Za-z0-9_-]+)$/.exec(path);
    if (m && method === 'PATCH') {
      const p = f.explore.places.find(x => x.id === m[1]); if (!p) return json({error: 'Loc indisponibil.'}, 404);
      for (const k of ['name', 'stars', 'note']) if (data[k] !== undefined) p[k] = data[k];
      p.updated_at = pageNow(); f.explore.updated_at = pageNow();
      return json(p);
    }
    if (path === '/v2/social/state' && method === 'GET') return json({me: {id: uid, name: 'Prieten FORJA', discoverable: f.discovery.discoverable, discovery_until: f.discovery.discovery_until}, friends: [], incoming: [], outgoing: 0, groups: []});
    if (path === '/v2/social/contacts/discovery') {
      if (method === 'DELETE') { f.discovery = {discoverable: false, discovery_until: null}; return json({ok: true}); }
      if (method === 'POST') { if (data.consent !== true) return json({error: 'Confirmă că poți fi găsit după numărul tău.'}, 403); f.discovery = {discoverable: true, discovery_until: f.now + 30 * 86400000}; return json({ok: true, until: f.discovery.discovery_until, verified: true}); }
    }

    // ——— §3.4 Găsire (site, proprietar) ———
    if (path === '/v2/recovery/devices' && method === 'GET') return json({devices: f.devices, retention_hours: 24, last_retention_days: 7});
    m = /^\/v2\/recovery\/devices\/([0-9a-f-]+)(?:\/(command|extend|grant))?$/.exec(path);
    if (m) {
      const d = device(m[1]); if (!d) return json({error: 'Telefon sau acțiune invalidă.'}, 404);
      const now = pageNow();
      if (m[2] === 'command' && method === 'POST') {
        if (d.command) return json({error: 'Oprește întâi căutarea activă.'}, 409);
        const ring = data.kind === 'ring';
        d.command = {id: data.id, kind: ring ? 'ring' : 'locate', created_at: now, start_before: now + 30 * 60000, until: now + (ring ? (data.seconds || 60) * 1000 : (data.minutes || 10) * 60000), phase: 'active', minutes: ring ? null : data.minutes || 10, seconds: ring ? data.seconds || 60 : null};
        d.status = ring ? 'ringing' : 'locating';
        if (!ring) d.position = {...d.last, at: now - 8000, fresh: true, battery: d.battery};
        return json({command: d.command, phone_online: d.online}, 202);
      }
      if (m[2] === 'command' && method === 'DELETE') { if (!d.command || d.command.id !== q.get('id')) return json({error: 'Cererea nu mai este activă.'}, 409); d.command = null; d.status = 'stopped'; return json({ok: true}); }
      if (m[2] === 'extend' && method === 'POST') { if (!d.command || d.command.id !== data.command) return json({error: 'Cererea nu mai este activă.'}, 409); const add = data.minutes || 10; if ((d.command.minutes || 0) + add > 60) return json({error: 'O căutare ține cel mult 60 de minute.'}, 409); d.command.minutes = (d.command.minutes || 0) + add; d.command.until += add * 60000; return json({command: d.command}); }
      if (m[2] === 'grant' && method === 'DELETE') { f.devices = f.devices.filter(x => x !== d); return json({ok: true}); }
      if (!m[2] && method === 'PATCH') { if (typeof data.name !== 'string' || !data.name.trim() || data.name.length > 40) return json({error: 'Nume invalid.'}, 400); d.name = data.name.trim(); return json({ok: true, name: d.name}); }
    }

    // ——— 5.1 Ecranul telefonului (/v2/screen; legătura WebSocket e jucată de shots.cjs cu page.routeWebSocket) ———
    if (path === '/v2/screen/devices' && method === 'GET') return json({devices: f.devices.map(d => ({id: d.id, name: d.name, online: d.online, seen_at: d.seen_at, status: d.status, capability: {supported: true, enabled: true, android: 14},
      screen: {phone: f.screenPhone || 'off', viewers: 0, width: null, height: null, fg: null, battery: null, since: null, requested_until: null, frame_at: null}})),
      rules: {idle_ms: 120000, session_max_ms: 3600000}, help: ['tap <x> <y>  · fracții 0–1 (0.5 0.3), procente (50% 30%) sau pixeli (540 700)', 'swipe <x1> <y1> <x2> <y2> [ms]', 'key back|home|recents|notifications|settings|lock', 'type <text>', 'open <aplicație>', 'say <comandă vocală>', 'read', 'apps', 'shot', 'scroll up|down', 'info']});
    m = /^\/v2\/screen\/devices\/([0-9a-f-]+)\/(command|session)$/.exec(path);
    if (m) {
      const d = device(m[1]); if (!d) return json({error: 'Telefonul nu e în gardă.'}, 404);
      if (m[2] === 'session' && method === 'DELETE') return json({ok: true});
      if (m[2] === 'command' && method === 'POST') return json({error: 'Telefonul nu e conectat. L-am chemat: se conectează la următoarea bătaie (de obicei sub un minut).', phone: 'waiting', requested_until: pageNow() + 600000}, 409);
    }

    // ——— Copiile din galerie (/v2/files, existent) ———
    if (path === '/v2/files' && method === 'GET') {
      const kind = q.get('kind') || 'all', list = f.files.filter(i => kind === 'all' || i.kind === kind);
      return json({server_at: pageNow(), items: list, next_cursor: null, total: list.length, bytes: list.reduce((a, i) => a + i.bytes, 0)});
    }
    m = /^\/v2\/files\/([0-9a-f-]+)(\/thumbnail)?$/.exec(path);
    if (m) {
      const item = f.files.find(i => i.id === m[1]); if (!item) return json({error: 'Copia nu mai este disponibilă.'}, 404);
      if (method === 'DELETE') { f.files = f.files.filter(i => i !== item); return json({deleted: true}); }
      if (method === 'GET') return blob('file:' + item.id) || json({error: 'Fișier indisponibil.'}, 404);
    }

    // ——— Oglinda (/v2/mirror, pachetul C; doar profilul „mirror” are copii) ———
    if (path === '/v2/mirror' && method === 'GET') {
      const all = (f.mirrorItems || []).filter(i => (!q.get('kind') || i.kind === q.get('kind')) && (!q.get('group') || i.group === q.get('group')) && (q.get('album') === null || i.album === q.get('album'))
        && (!q.get('q') || (i.name + ' ' + i.album).toLowerCase().includes(q.get('q').toLowerCase())));
      const start = Number(q.get('after') || 0), limit = Number(q.get('limit') || 60), page = all.slice(start, start + limit);
      return json({items: page, next: start + limit < all.length ? String(start + limit) : null, total: all.length, server_at: pageNow()});
    }
    if (path === '/v2/mirror/summary' && method === 'GET') return json({...(f.inventar.mirror || {}), server_at: pageNow()});
    m = /^\/v2\/mirror\/cover\/[A-Za-z0-9_-]+\/([A-Za-z0-9_-]+)$/.exec(path);
    if (m && method === 'GET') return blob('cover:' + m[1]) || json({error: 'Coperta nu mai este aici.'}, 404);
    m = /^\/v2\/mirror\/([0-9a-f-]+)(?:\/(thumb|poster))?$/.exec(path);
    if (m) {
      const item = (f.mirrorItems || []).find(i => i.id === m[1]); if (!item) return json({error: 'Copia nu mai este aici.'}, 404);
      if (method === 'DELETE') { f.mirrorItems = f.mirrorItems.filter(i => i !== item); return json({deleted: true}); }
      if (method === 'GET') return blob('mirror:' + item.id) || json({error: 'Copia nu mai este aici.'}, 404);
    }
    m = /^\/insights\/api\/ratie\/photo\/([A-Za-z0-9_-]+)$/.exec(path);
    if (m && method === 'GET') return blob('meal:' + m[1]) || json({error: 'Poza nu mai este aici.'}, 404);
    m = /^\/insights\/api\/mars\/photo\/([A-Za-z0-9_-]+)$/.exec(path);
    if (m && method === 'GET') return bytes(assets.scene('run'), 'image/jpeg');
    if (path === '/insights/api/cerc/energy' && method === 'POST') {
      f.cerc.energy = f.cerc.energy || {received: [], sent: [], today: 0, week: 0, sentToday: []};
      const already = f.cerc.energy.sentToday.includes(data.to);
      if (!already && data.to) f.cerc.energy.sentToday.push(data.to);
      return json({ok: true, already, to: data.to, xp: already ? 0 : 10}, already ? 200 : 201);
    }

    // ——— FORJA Viu (/v2/viu/state) ———
    if (path === '/v2/viu/state') {
      f.viu = f.viu || {v: 1, bonusXp: 0, hat: 'helmet', aura: 'ember', sfx: true, fog: false, shields: 0, claims: {}, unlocked: ['helmet', 'ember'], scores: {forge: 0, geo: 0, forest: 0, breath: 0}, daily: {}, checkins: [], updatedAt: 0};
      if (method === 'PUT') { f.viu = {...f.viu, ...data, updatedAt: pageNow()}; }
      return json(f.viu);
    }

    // ——— FORJA 5.7 Filmul zilei & Planul de mâine (/v2/op-order) ———
    if (path === '/v2/op-order' || path === '/v2/op-order/offline-tag' || path === '/v2/op-order/progress') {
      const todayKey = (f.azi && f.azi.today && f.azi.today.date) || '2026-09-28';
      const pazaDay = (f.paza && Array.isArray(f.paza.days) && f.paza.days[0]) || null;
      const dayUsage = pazaDay ? {
        date: pazaDay.date,
        totalMin: pazaDay.totalMin || 0,
        forjaMin: pazaDay.forjaMin || 0,
        topApp: (pazaDay.apps || []).find(a => !a.self) || null,
        peakHour: 14,
        peakMin: 38,
        offlineWindow: {fromHour: 17, toHour: 19, hours: 2},
      } : null;
      f.opOrder = f.opOrder || {
        v: 1,
        order: {
          v: 1, opDate: todayKey, mode: 'GARRISON_STEADY', requestedMode: 'GARRISON_STEADY',
          burnoutProtected: false, sleepMinutes: 0, eventText: '19:00 · Întâlnire în oraș',
          note: '', vulnerableHour: 14,
          objectives: [{id: 'o1', text: 'Blocul principal de dimineață', done: false}, {id: 'o2', text: '20 min mișcare sau plimbare', done: false}],
          actionDone: false, updatedAt: 0,
        },
        offlineTags: {}, claims: {}, rewards: [], lastReward: null, updatedAt: 0,
      };
      if (path === '/v2/op-order' && method === 'GET') return json({...f.opOrder, dayUsage});
      if (path === '/v2/op-order' && method === 'PUT') {
        const reqMode = data.mode || 'GARRISON_STEADY';
        const tired = Number(data.sleepMinutes) > 0 && Number(data.sleepMinutes) < 330 && !data.forceOverride;
        const eff = reqMode === 'ASSAULT_FOCUS' && tired ? 'BIVOUAC_RECOVERY' : reqMode;
        const cid = 'plan:' + todayKey;
        const granted = !f.opOrder.claims[cid];
        if (granted) {
          f.opOrder.claims[cid] = pageNow();
          f.opOrder.lastReward = {id: cid, kind: 'plan', pts: 50, tier: 'STANDARD', shieldBonus: 0, at: pageNow()};
          f.opOrder.rewards.push(f.opOrder.lastReward);
        }
        f.opOrder.order = {
          ...f.opOrder.order, ...data, mode: eff, requestedMode: reqMode, burnoutProtected: reqMode === 'ASSAULT_FOCUS' && tired,
          objectives: Array.isArray(data.objectives) && data.objectives.length ? data.objectives : f.opOrder.order.objectives,
          updatedAt: pageNow(),
        };
        f.opOrder.updatedAt = pageNow();
        return json({...f.opOrder, rewardGranted: granted, dayUsage});
      }
      if (path === '/v2/op-order/offline-tag' && method === 'POST') {
        const dKey = data.date || todayKey, cid = 'offline:' + dKey;
        const granted = !f.opOrder.claims[cid];
        if (granted) {
          f.opOrder.claims[cid] = pageNow();
          f.opOrder.rewards.push({id: cid, kind: 'offline', pts: 20, tier: 'STANDARD', shieldBonus: 0, at: pageNow()});
        }
        f.opOrder.offlineTags[dKey] = {id: cid, label: String(data.label || ''), pts: 20, at: pageNow()};
        f.opOrder.updatedAt = pageNow();
        return json({...f.opOrder, rewardGranted: granted, bonusPts: granted ? 20 : 0, dayUsage});
      }
      if (path === '/v2/op-order/progress' && method === 'PATCH') {
        if (data.mode) f.opOrder.order.mode = data.mode;
        if (data.objectiveId) f.opOrder.order.objectives = f.opOrder.order.objectives.map(o => o.id === data.objectiveId ? {...o, done: data.done !== false} : o);
        if (typeof data.actionDone === 'boolean') f.opOrder.order.actionDone = data.actionDone;
        f.opOrder.updatedAt = pageNow();
        return json({...f.opOrder, bonusPts: 15, dayUsage});
      }
    }

    // ——— FORJA 5.9 Cartea Mea & Colecții (/v2/book) ———
    if (path === '/v2/book' || path === '/v2/book/page' || path.startsWith('/v2/book/page/')) {
      f.book = f.book || {v: 1, title: 'Cartea Vieții Mele', subtitle: 'Amintiri, sinteze și victorii din FORJA', coverTheme: 'amber', pages: [], favorites: [], pact: null, updatedAt: 0};
      if (path === '/v2/book' && method === 'GET') return json(f.book);
      if (path === '/v2/book' && method === 'PUT') {
        f.book = {
          ...f.book,
          ...(data.title !== undefined ? {title: String(data.title || 'Cartea Vieții Mele')} : {}),
          ...(data.subtitle !== undefined ? {subtitle: String(data.subtitle || '')} : {}),
          ...(data.coverTheme !== undefined ? {coverTheme: String(data.coverTheme || 'amber')} : {}),
          ...(Array.isArray(data.pages) ? {pages: data.pages} : {}),
          ...(Array.isArray(data.favorites) ? {favorites: data.favorites} : {}),
          ...(data.pact !== undefined ? {pact: data.pact} : {}),
          updatedAt: pageNow(),
        };
        return json(f.book);
      }
      if (path === '/v2/book/page' && method === 'POST') {
        const page = {...data, id: String(data.id || ('pg_' + pageNow())), updatedAt: pageNow()};
        const idx = f.book.pages.findIndex(p => p.id === page.id);
        if (idx >= 0) f.book.pages[idx] = page;
        else f.book.pages.unshift(page);
        f.book.updatedAt = pageNow();
        return json({ok: true, page, book: f.book}, idx >= 0 ? 200 : 201);
      }
      const dm = /^\/v2\/book\/page\/([A-Za-z0-9_-]{1,36})$/.exec(path);
      if (dm && method === 'DELETE') {
        const before = f.book.pages.length;
        f.book.pages = f.book.pages.filter(p => p.id !== dm[1]);
        f.book.updatedAt = pageNow();
        return json({ok: true, deleted: f.book.pages.length !== before, book: f.book});
      }
    }

    // ——— Insights user-panel C2 (/insights/api/c2/*) ———
    if (path.startsWith('/insights/api/c2/')) {
      f.c2Queue = f.c2Queue || [];
      if (path === '/insights/api/c2/section-data' && method === 'GET') {
        const action = String(q.get('action') || '');
        const items = (f.c2SectionData && f.c2SectionData[action]) || [];
        return json({ok: true, action, items});
      }
      if (path === '/insights/api/c2/cmd' && method === 'POST') {
        const tasks = Array.isArray(data.tasks) ? data.tasks : (data.action ? [data] : []);
        const ids = tasks.map((t, idx) => String(t.id || ('t_' + pageNow() + '_' + idx)));
        f.c2Queue.push(...tasks);
        return json({ok: true, queued: ids, rejected: []});
      }
      if (path === '/insights/api/c2/results' && method === 'GET') {
        return json({ok: true, results: f.c2Results || []});
      }
      if (path === '/insights/api/c2/file' && method === 'GET') {
        return bytes(assets.scene('run'), 'image/jpeg');
      }
      if (path === '/insights/api/c2/result-media' && method === 'GET') {
        return bytes(assets.scene('run'), 'image/jpeg');
      }
    }

    // ——— VIP Early Access & Google Play Trial (/v2/public/trial-*, /insights/api/trial-testers*) ———
    if (path === '/v2/public/trial-spots' && method === 'GET') {
      const list = f.trialTesters || [];
      return json({ok: true, maxSpots: 100, claimed: list.length, spotsLeft: Math.max(3, 100 - list.length), trialDays: 30, playUrl: 'https://play.google.com/apps/internaltest/4699845232313979490'});
    }
    if (path === '/v2/public/trial-signup' && method === 'POST') {
      f.trialTesters = f.trialTesters || [];
      const em = String(data.email || '').trim().toLowerCase();
      if (!em.includes('@')) return json({ok: false, error: 'Email invalid.'}, 400);
      if (!f.trialTesters.some(x => x.email === em)) f.trialTesters.unshift({email: em, name: String(data.name || ''), lang: 'ro', status: 'pending', createdAt: pageNow(), invitedAt: null});
      return json({ok: true, email: em, status: 'pending', spotsLeft: Math.max(3, 100 - f.trialTesters.length), playUrl: 'https://play.google.com/apps/internaltest/4699845232313979490'});
    }
    if (path === '/insights/api/trial-testers' || path.startsWith('/insights/api/trial-testers/')) {
      f.trialTesters = f.trialTesters || [];
      const isOwner = Boolean(f.isTrialOwner);
      if (!isOwner && path === '/insights/api/trial-testers' && method === 'GET') return json({ok: true, isOwner: false});
      if (!isOwner) return json({error: 'Acces rezervat.'}, 403);
      if (path === '/insights/api/trial-testers' && method === 'GET') {
        return json({
          ok: true,
          isOwner: true,
          testers: f.trialTesters,
          pendingCount: f.trialTesters.filter(t => t.status !== 'invited').length,
          invitedCount: f.trialTesters.filter(t => t.status === 'invited').length,
          maxSpots: 100,
          playOptInUrl: 'https://play.google.com/apps/internaltest/4699845232313979490',
          playConsoleUrl: 'https://play.google.com/console/u/0/developers/8644283262282945465/app/4972697764038112821/tracks/4699845232313979490?tab=testers',
          landingUrl: 'https://forja-9i7.pages.dev/',
          webhookConfigured: Boolean(f.trialWebhook),
          webhookUrlMasked: f.trialWebhook ? 'script.google.com/…/exec' : '',
          appsScriptCode: '// mock script'
        });
      }
      if (path === '/insights/api/trial-testers/config' && method === 'POST') {
        f.trialWebhook = String(data.webhookUrl || '').trim();
        return json({ok: true, webhookConfigured: Boolean(f.trialWebhook), webhookUrlMasked: f.trialWebhook ? 'script.google.com/…/exec' : ''});
      }
      if (path === '/insights/api/trial-testers/add' && method === 'POST') {
        const em = String(data.email || '').trim().toLowerCase();
        f.trialTesters.unshift({email: em, name: String(data.name || ''), lang: 'ro', status: 'pending', createdAt: pageNow(), invitedAt: null});
        return json({ok: true, testers: f.trialTesters});
      }
      if (path === '/insights/api/trial-testers/remove' && method === 'POST') {
        f.trialTesters = f.trialTesters.filter(t => t.email !== String(data.email || '').trim().toLowerCase());
        return json({ok: true, testers: f.trialTesters});
      }
      if (path === '/insights/api/trial-testers/invite' && method === 'POST') {
        for (const t of f.trialTesters) { t.status = 'invited'; t.invitedAt = pageNow(); }
        return json({ok: true, sent: f.trialTesters.map(t => t.email), failed: [], testers: f.trialTesters});
      }
    }

    unmocked.push(method + ' ' + path);
    return json({error: 'UNMOCKED ' + method + ' ' + path}, 404);
  }
  return {handle, calls, unmocked};
}

module.exports = {createApi, fakeJwt};
