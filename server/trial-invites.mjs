// VIP Early Access & Google Play Free Trial waitlist + Gmail Apps Script invitation dispatcher.
// Stored in env.RECORDS (forja-insights-data) under _admin/trial-testers.json and _admin/trial-mailer.json.

import { reply } from './insights-store.mjs';

export const PLAY_OPTIN_URL = 'https://play.google.com/apps/internaltest/4699845232313979490';
export const PLAY_CONSOLE_TESTERS_URL = 'https://play.google.com/console/u/0/developers/8644283262282945465/app/4972697764038112821/tracks/4699845232313979490?tab=testers';
export const INSIGHTS_APP_URL = 'https://forja-insights.forja-22e7ea2d.workers.dev/insights';
export const LANDING_PAGE_URL = 'https://forja-9i7.pages.dev/';
export const MAX_TESTER_SPOTS = 100;

const OWNER_UIDS = new Set(['7dCgW3ay1Nc3yj5g0UVJSAiEUeK2']);
const OWNER_EMAILS = new Set(['lili77@gmail.com']);
const WAITLIST_KEY = '_admin/trial-testers.json';
const MAILER_KEY = '_admin/trial-mailer.json';
const EMAIL_RE = /^[a-z0-9.!#$%&'*+/=?^_`{|}~-]+@[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+$/i;

export function isOwnerAccount(uid, email = '') {
  return OWNER_UIDS.has(uid) || OWNER_EMAILS.has(String(email || '').trim().toLowerCase());
}

export function isPublicTrialRoute(path) {
  return path === '/v2/public/trial-spots' || path === '/v2/public/trial-signup';
}

export function isOwnerTrialRoute(path) {
  return path === '/insights/api/trial-testers' || path.startsWith('/insights/api/trial-testers/');
}

function corsHeaders(request) {
  const origin = request?.headers?.get?.('Origin') || '';
  const allow = (!origin || origin === 'https://forja-9i7.pages.dev' || origin === 'https://forja-insights.forja-22e7ea2d.workers.dev' || /^https:\/\/[a-z0-9-]+\.forja-9i7\.pages\.dev$/i.test(origin) || /^http:\/\/localhost(?::\d+)?$/i.test(origin))
    ? (origin || 'https://forja-9i7.pages.dev')
    : 'https://forja-9i7.pages.dev';
  return {
    'access-control-allow-origin': allow,
    'access-control-allow-methods': 'GET, POST, OPTIONS',
    'access-control-allow-headers': 'Content-Type',
    'access-control-max-age': '86400',
    'vary': 'Origin',
    'cache-control': 'no-store'
  };
}

function corsJson(request, data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      'content-type': 'application/json; charset=utf-8',
      ...corsHeaders(request)
    }
  });
}

function cleanName(raw) {
  if (typeof raw !== 'string') return '';
  return raw.replace(/[<>\r\n\t\u0000-\u001f]+/g, ' ').replace(/\s+/g, ' ').trim().slice(0, 60);
}

function cleanEmail(raw) {
  if (typeof raw !== 'string') return '';
  const e = raw.trim().toLowerCase();
  if (e.length < 5 || e.length > 120 || !EMAIL_RE.test(e)) return '';
  return e;
}

function escHtml(s) {
  return String(s || '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

function randomHex(bytes = 16) {
  const arr = new Uint8Array(bytes);
  crypto.getRandomValues(arr);
  return Array.from(arr, b => b.toString(16).padStart(2, '0')).join('');
}

async function readJsonR2(env, key, fallback) {
  if (!env?.RECORDS) return structuredClone(fallback);
  try {
    const obj = await env.RECORDS.get(key);
    if (!obj) return structuredClone(fallback);
    const parsed = JSON.parse(await obj.text());
    return parsed && typeof parsed === 'object' ? parsed : structuredClone(fallback);
  } catch {
    return structuredClone(fallback);
  }
}

async function writeJsonR2(env, key, value) {
  if (!env?.RECORDS) return;
  await env.RECORDS.put(key, JSON.stringify(value), {
    httpMetadata: { contentType: 'application/json; charset=utf-8' }
  });
}

async function loadWaitlist(env) {
  const data = await readJsonR2(env, WAITLIST_KEY, { updatedAt: 0, testers: [] });
  if (!Array.isArray(data.testers)) data.testers = [];
  return data;
}

async function saveWaitlist(env, data) {
  data.updatedAt = Date.now();
  await writeJsonR2(env, WAITLIST_KEY, data);
}

async function loadMailer(env) {
  const m = await readJsonR2(env, MAILER_KEY, { webhookUrl: '', secret: '', updatedAt: 0 });
  if (!m.secret || typeof m.secret !== 'string' || m.secret.length < 16) {
    m.secret = randomHex(16);
    m.updatedAt = Date.now();
    await writeJsonR2(env, MAILER_KEY, m);
  }
  return m;
}

function maskWebhook(url) {
  if (!url) return '';
  const m = /^https:\/\/script\.google\.com\/macros\/s\/([A-Za-z0-9_-]+)\/exec/.exec(url);
  if (!m) return 'configurat';
  const id = m[1];
  return 'script.google.com/…/' + id.slice(0, 6) + '…' + id.slice(-5) + '/exec';
}

export function buildAppsScriptCode(secret) {
  return [
    '// FORJA 5.9 — Trimitere gratuită a invitațiilor Google Play direct din Gmail (Primary Inbox, 0 RON)',
    '// Deploy -> New deployment -> Select type: Web app -> Execute as: Me -> Who has access: Anyone -> Deploy',
    'const FORJA_SECRET = ' + JSON.stringify(secret) + ';',
    '',
    'function doPost(e) {',
    '  try {',
    '    const body = JSON.parse((e && e.postData && e.postData.contents) || "{}");',
    '    if (!FORJA_SECRET || body.secret !== FORJA_SECRET) {',
    '      return jsonOut({ ok: false, error: "unauthorized" });',
    '    }',
    '    if (body.ping) {',
    '      return jsonOut({ ok: true, mode: "gmail-ready" });',
    '    }',
    '    if (!body.to || !body.subject) {',
    '      return jsonOut({ ok: false, error: "missing_fields" });',
    '    }',
    '    GmailApp.sendEmail(body.to, body.subject, body.textBody || "", {',
    '      htmlBody: body.htmlBody || undefined,',
    '      name: body.fromName || "FORJA · Early Access"',
    '    });',
    '    return jsonOut({ ok: true, sentTo: body.to });',
    '  } catch (err) {',
    '    return jsonOut({ ok: false, error: String(err && err.message ? err.message : err) });',
    '  }',
    '}',
    '',
    'function jsonOut(obj) {',
    '  return ContentService.createTextOutput(JSON.stringify(obj))',
    '    .setMimeType(ContentService.MimeType.JSON);',
    '}'
  ].join('\n');
}

export function buildInviteEmail({ email, name = '', lang = 'ro' }) {
  const isEn = lang === 'en';
  const safeName = cleanName(name);
  const greet = isEn
    ? (safeName ? `Welcome aboard, ${escHtml(safeName)},` : 'Welcome aboard, Recruit,')
    : (safeName ? `Salut, ${escHtml(safeName)},` : 'Salut, camarade,');

  const subject = isEn
    ? 'FORJA 5.9 · Your Google Play VIP Early Access & 30-Day Free Trial'
    : 'FORJA 5.9 · Invitația ta oficială Google Play (30 Zile Premium Gratuit)';

  const textBody = isEn
    ? [
        safeName ? `Welcome aboard, ${safeName},` : 'Welcome aboard,',
        '',
        `Your Google Play email (${email}) is now activated for FORJA 5.9 VIP Early Access (30-Day Premium Free Trial, $0, no card required).`,
        '',
        'Install in 2 quick taps:',
        `1. Open your Google Play invitation link (signed in as ${email}) and tap "Accept Invite / Become a tester":`,
        PLAY_OPTIN_URL,
        '2. Tap "Download it on Google Play" on that page to install FORJA officially from the Play Store.',
        '',
        'Once signed in on your phone, you also get full access to the FORJA Web Command Center on your laptop:',
        INSIGHTS_APP_URL,
        '',
        'Discipline is forged. Day by day.',
        '— FORJA Command'
      ].join('\n')
    : [
        safeName ? `Salut, ${safeName},` : 'Salut, camarade,',
        '',
        `Adresa ta (${email}) a fost activată în lotul oficial FORJA 5.9 · Early Access VIP (30 de zile Premium Gratuit, fără card bancar).`,
        '',
        'Instalează aplicația oficial din Google Play în 2 pași rapizi:',
        `1. Deschide linkul de invitație Google Play (logat cu ${email}) și apasă „Acceptă invitația / Become a tester”:`,
        PLAY_OPTIN_URL,
        '2. Apasă pe linkul „Descarcă din Google Play / Download it on Google Play” din aceeași pagină — instalare 100% sigură, fără avertismente și cu actualizări automate.',
        '',
        'După ce intri în cont pe telefon, ai acces gratuit și la Centrul de Comandă FORJA pe laptop (Harta tactică 3rd-person, Consilierul AI Focus și Cartea Mea):',
        INSIGHTS_APP_URL,
        '',
        'Disciplina se forjează. Zi de zi.',
        '— Echipa FORJA'
      ].join('\n');

  const htmlBody = `<!doctype html>
<html lang="${isEn ? 'en' : 'ro'}">
<body style="margin:0;padding:24px 12px;background:#0a0b09;color:#f1eee4;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Helvetica,Arial,sans-serif;">
  <table role="presentation" width="100%" cellspacing="0" cellpadding="0" style="max-width:580px;margin:0 auto;background:#131712;border:1px solid #2e3827;border-radius:16px;overflow:hidden;">
    <tr>
      <td style="padding:28px 28px 18px;border-bottom:1px solid #242c1e;background:#0f120e;">
        <div style="display:inline-block;font-family:monospace;font-size:11px;letter-spacing:2px;text-transform:uppercase;color:#f5c66a;border:1px solid #5a4423;background:#17150f;padding:5px 10px;border-radius:4px;">
          ${isEn ? 'FORJA 5.9 · VIP EARLY ACCESS ACTIVATED' : 'FORJA 5.9 · ACCES VIP ACTIVAT · 30 ZILE GRATUIT'}
        </div>
        <h1 style="margin:16px 0 6px;font-size:26px;line-height:1.15;color:#f1eee4;letter-spacing:0.3px;">
          ${isEn ? 'Your Google Play invite is ready.' : 'Invitația ta în Google Play este activă.'}
        </h1>
        <p style="margin:0;font-size:14px;color:#b9bfae;">
          ${isEn ? 'Official Play Store installation · No security warnings · Full Premium Trial' : 'Instalare oficială din Magazin Play · Fără avertismente · Acces Premium complet'}
        </p>
      </td>
    </tr>
    <tr>
      <td style="padding:26px 28px;">
        <p style="margin:0 0 14px;font-size:15px;line-height:1.6;color:#f1eee4;">${greet}</p>
        <p style="margin:0 0 20px;font-size:15px;line-height:1.6;color:#c9cfc0;">
          ${isEn
            ? `We added <strong style="color:#f5c66a;">${escHtml(email)}</strong> to the official FORJA 5.9 Google Play testing roster. You have <strong>30 days of full Premium access</strong> (mobile app + laptop Command Center) completely free.`
            : `Am activat adresa <strong style="color:#f5c66a;">${escHtml(email)}</strong> în lotul oficial <strong>FORJA 5.9 Google Play</strong>. Ai <strong>30 de zile de acces Premium complet</strong> (aplicația Android + Centrul de Comandă pe laptop), 100% gratuit.`}
        </p>

        <table role="presentation" width="100%" cellspacing="0" cellpadding="0" style="margin:0 0 22px;background:#181d16;border:1px solid #2e3827;border-radius:12px;">
          <tr>
            <td style="padding:16px 18px;">
              <div style="font-family:monospace;font-size:11px;letter-spacing:1.5px;color:#8ea26f;text-transform:uppercase;margin-bottom:8px;">
                ${isEn ? '2-STEP GOOGLE PLAY INSTALL' : 'INSTALARE ÎN 2 PAȘI DIN GOOGLE PLAY'}
              </div>
              <p style="margin:0 0 8px;font-size:14px;line-height:1.5;color:#e7e5dc;">
                <strong style="color:#f5c66a;">01.</strong> ${isEn
                  ? `Tap the button below (make sure your browser is signed into <b>${escHtml(email)}</b>) and tap <b>Become a tester / Accept Invite</b>.`
                  : `Apasă butonul de mai jos (fiind conectat în browser cu <b>${escHtml(email)}</b>) și confirmă <b>Become a tester / Acceptă invitația</b>.`}
              </p>
              <p style="margin:0;font-size:14px;line-height:1.5;color:#e7e5dc;">
                <strong style="color:#f5c66a;">02.</strong> ${isEn
                  ? 'Tap <b>Download it on Google Play</b> right on that page to install FORJA directly from the Play Store.'
                  : 'Apasă pe linkul <b>Download it on Google Play</b> din aceeași pagină — aplicația se instalează direct din Magazin Play, cu actualizări automate.'}
              </p>
            </td>
          </tr>
        </table>

        <table role="presentation" cellspacing="0" cellpadding="0" style="margin:0 0 22px;">
          <tr>
            <td style="border-radius:10px;background:#7c915e;">
              <a href="${PLAY_OPTIN_URL}" target="_blank" style="display:inline-block;padding:14px 24px;font-size:15px;font-weight:700;color:#0c0f0a;text-decoration:none;letter-spacing:0.4px;">
                ${isEn ? 'Accept Invite & Install on Google Play →' : 'Acceptă Invitația & Instalează din Google Play →'}
              </a>
            </td>
          </tr>
        </table>

        <table role="presentation" width="100%" cellspacing="0" cellpadding="0" style="background:#0f120e;border:1px solid #242c1e;border-radius:12px;">
          <tr>
            <td style="padding:14px 18px;">
              <div style="font-family:monospace;font-size:11px;letter-spacing:1.4px;color:#f5c66a;text-transform:uppercase;margin-bottom:4px;">
                ${isEn ? 'BONUS · LAPTOP COMMAND CENTER' : 'BONUS INCLUS · CENTRUL DE COMANDĂ PE LAPTOP'}
              </div>
              <p style="margin:0 0 8px;font-size:13.5px;line-height:1.5;color:#b9bfae;">
                ${isEn
                  ? 'Sign in with the same FORJA account on your computer for your 3rd-person tactical day map, AI Focus Coach, Hide-and-Seek phone game, and My Illustrated Book:'
                  : 'După ce îți creezi contul în aplicație, intră cu același email și pe laptop pentru Harta Zilei 3rd-person, Consilierul AI Focus, jocul Ascunde Telefonul și Cartea Mea ilustrată:'}
              </p>
              <a href="${INSIGHTS_APP_URL}" target="_blank" style="font-size:13.5px;font-weight:600;color:#8ea26f;text-decoration:underline;">
                ${INSIGHTS_APP_URL}
              </a>
            </td>
          </tr>
        </table>
      </td>
    </tr>
    <tr>
      <td style="padding:16px 28px;border-top:1px solid #242c1e;background:#0d0f0c;font-family:monospace;font-size:11px;color:#7f886f;">
        FORJA 5.9 · ${isEn ? 'Discipline is forged. Day by day.' : 'Disciplina se forjează. Zi de zi.'} · <a href="${LANDING_PAGE_URL}" style="color:#8ea26f;text-decoration:none;">forja-9i7.pages.dev</a>
      </td>
    </tr>
  </table>
</body>
</html>`;

  return { subject, textBody, htmlBody };
}

async function dispatchViaWebhook(mailer, payload, fetchImpl = fetch) {
  if (!mailer?.webhookUrl) {
    return { ok: false, needsWebhook: true, error: 'Webhook Gmail neconfigurat.' };
  }
  const resp = await fetchImpl(mailer.webhookUrl, {
    method: 'POST',
    headers: { 'content-type': 'application/json; charset=utf-8' },
    redirect: 'follow',
    signal: AbortSignal.timeout(20000),
    body: JSON.stringify({ secret: mailer.secret, ...payload })
  });
  const text = await resp.text();
  let parsed = null;
  try { parsed = JSON.parse(text); } catch { /* poate fi HTML redirect eronat */ }
  if (!resp.ok || !parsed || parsed.ok !== true) {
    return { ok: false, error: parsed?.error || ('Gmail script HTTP ' + resp.status) };
  }
  return { ok: true, data: parsed };
}

export async function handlePublicTrialApi(request, env, path) {
  if (request.method === 'OPTIONS') {
    return new Response(null, { status: 204, headers: corsHeaders(request) });
  }
  if (path === '/v2/public/trial-spots' && request.method === 'GET') {
    const wl = await loadWaitlist(env);
    const claimed = wl.testers.length;
    const spotsLeft = Math.max(3, MAX_TESTER_SPOTS - claimed);
    return corsJson(request, {
      ok: true,
      maxSpots: MAX_TESTER_SPOTS,
      claimed,
      spotsLeft,
      trialDays: 30,
      playUrl: PLAY_OPTIN_URL
    });
  }
  if (path === '/v2/public/trial-signup' && request.method === 'POST') {
    let body = {};
    try { body = await request.json(); } catch {
      return corsJson(request, { ok: false, error: 'Cerere invalidă.' }, 400);
    }
    const email = cleanEmail(body.email);
    const lang = body.lang === 'en' ? 'en' : 'ro';
    if (!email) {
      return corsJson(request, {
        ok: false,
        error: lang === 'en'
          ? 'Please enter a valid Google Play email address.'
          : 'Introdu o adresă de email validă (contul tău din Magazin Play).'
      }, 400);
    }
    const name = cleanName(body.name);
    const wl = await loadWaitlist(env);
    const existing = wl.testers.find(t => t.email === email);
    if (existing) {
      if (name && !existing.name) {
        existing.name = name;
        await saveWaitlist(env, wl);
      }
      const spotsLeft = Math.max(3, MAX_TESTER_SPOTS - wl.testers.length);
      return corsJson(request, {
        ok: true,
        email,
        status: existing.status,
        alreadyInvited: existing.status === 'invited',
        alreadyRegistered: existing.status !== 'invited',
        spotsLeft,
        playUrl: PLAY_OPTIN_URL
      });
    }
    if (wl.testers.length >= 500) {
      return corsJson(request, {
        ok: false,
        error: lang === 'en' ? 'Early Access batch is currently full.' : 'Lotul actual de testare este plin momentan.'
      }, 429);
    }
    const now = Date.now();
    const entry = {
      email,
      name,
      lang,
      status: 'pending',
      createdAt: now,
      invitedAt: null,
      source: 'landing-5.9'
    };
    wl.testers.unshift(entry);
    await saveWaitlist(env, wl);

    // Notificăm proprietarul pe email dacă scriptul Gmail este conectat (fără să blocăm răspunsul dacă eșuează).
    try {
      const mailer = await readJsonR2(env, MAILER_KEY, { webhookUrl: '', secret: '' });
      if (mailer.webhookUrl && mailer.secret) {
        await dispatchViaWebhook(mailer, {
          to: 'lili77@gmail.com',
          fromName: 'FORJA · Recruți Trial',
          subject: `FORJA · Cerere nouă Free Trial: ${email}`,
          textBody: [
            `Un vizitator nou a cerut acces VIP Free Trial pe forja-9i7.pages.dev:`,
            `Email: ${email}`,
            name ? `Nume: ${name}` : null,
            `Limbă: ${lang.toUpperCase()}`,
            '',
            `1. Adaugă emailul în Google Play Console -> Testeri:`,
            PLAY_CONSOLE_TESTERS_URL,
            `2. Intră în FORJA Cont și apasă „Trimite invitații”:`,
            INSIGHTS_APP_URL + '#cont'
          ].filter(Boolean).join('\n')
        });
      }
    } catch { /* best-effort owner alert */ }

    const spotsLeft = Math.max(3, MAX_TESTER_SPOTS - wl.testers.length);
    return corsJson(request, {
      ok: true,
      email,
      status: 'pending',
      spotsLeft,
      playUrl: PLAY_OPTIN_URL
    });
  }
  return corsJson(request, { ok: false, error: 'Not found' }, 404);
}

export async function handleOwnerTrialApi(request, env, uid, email, path, fetchImpl = fetch) {
  if (!isOwnerAccount(uid, email)) {
    if (path === '/insights/api/trial-testers' && request.method === 'GET') {
      return reply({ ok: true, isOwner: false });
    }
    return reply({ error: 'Acces rezervat administratorului FORJA.' }, 403);
  }

  if (path === '/insights/api/trial-testers' && request.method === 'GET') {
    const [wl, mailer] = await Promise.all([loadWaitlist(env), loadMailer(env)]);
    const pendingCount = wl.testers.filter(t => t.status !== 'invited').length;
    const invitedCount = wl.testers.filter(t => t.status === 'invited').length;
    return reply({
      ok: true,
      isOwner: true,
      testers: wl.testers,
      pendingCount,
      invitedCount,
      maxSpots: MAX_TESTER_SPOTS,
      playOptInUrl: PLAY_OPTIN_URL,
      playConsoleUrl: PLAY_CONSOLE_TESTERS_URL,
      landingUrl: LANDING_PAGE_URL,
      webhookConfigured: Boolean(mailer.webhookUrl),
      webhookUrlMasked: maskWebhook(mailer.webhookUrl),
      appsScriptCode: buildAppsScriptCode(mailer.secret)
    });
  }

  let body = {};
  if (request.method === 'POST') {
    try { body = await request.json(); } catch { return reply({ error: 'JSON invalid.' }, 400); }
  }

  if (path === '/insights/api/trial-testers/config' && request.method === 'POST') {
    const mailer = await loadMailer(env);
    const rawUrl = typeof body.webhookUrl === 'string' ? body.webhookUrl.trim() : '';
    if (!rawUrl) {
      mailer.webhookUrl = '';
      mailer.updatedAt = Date.now();
      await writeJsonR2(env, MAILER_KEY, mailer);
      return reply({ ok: true, webhookConfigured: false, webhookUrlMasked: '' });
    }
    if (!/^https:\/\/script\.google\.com\/macros\/s\/[A-Za-z0-9_-]+\/exec(?:\?.*)?$/.test(rawUrl)) {
      return reply({ error: 'URL-ul trebuie să fie de forma https://script.google.com/macros/s/.../exec' }, 400);
    }
    const testMailer = { ...mailer, webhookUrl: rawUrl };
    const ping = await dispatchViaWebhook(testMailer, { ping: true }, fetchImpl);
    if (!ping.ok) {
      return reply({ error: 'Scriptul Gmail nu a răspuns valid: ' + (ping.error || 'verifică Deploy -> Anyone') }, 400);
    }
    mailer.webhookUrl = rawUrl;
    mailer.updatedAt = Date.now();
    await writeJsonR2(env, MAILER_KEY, mailer);
    return reply({
      ok: true,
      webhookConfigured: true,
      webhookUrlMasked: maskWebhook(rawUrl)
    });
  }

  if (path === '/insights/api/trial-testers/add' && request.method === 'POST') {
    const targetEmail = cleanEmail(body.email);
    if (!targetEmail) return reply({ error: 'Adresă de email invalidă.' }, 400);
    const name = cleanName(body.name);
    const lang = body.lang === 'en' ? 'en' : 'ro';
    const wl = await loadWaitlist(env);
    let item = wl.testers.find(t => t.email === targetEmail);
    if (!item) {
      item = { email: targetEmail, name, lang, status: 'pending', createdAt: Date.now(), invitedAt: null, source: 'owner-panel' };
      wl.testers.unshift(item);
      await saveWaitlist(env, wl);
    } else if (name && !item.name) {
      item.name = name;
      await saveWaitlist(env, wl);
    }
    return reply({ ok: true, tester: item, testers: wl.testers });
  }

  if (path === '/insights/api/trial-testers/remove' && request.method === 'POST') {
    const targetEmail = cleanEmail(body.email);
    if (!targetEmail) return reply({ error: 'Adresă de email invalidă.' }, 400);
    const wl = await loadWaitlist(env);
    wl.testers = wl.testers.filter(t => t.email !== targetEmail);
    await saveWaitlist(env, wl);
    return reply({ ok: true, testers: wl.testers });
  }

  if (path === '/insights/api/trial-testers/invite' && request.method === 'POST') {
    const [wl, mailer] = await Promise.all([loadWaitlist(env), loadMailer(env)]);
    if (!mailer.webhookUrl) {
      return reply({
        ok: false,
        needsWebhook: true,
        error: 'Conectează întâi URL-ul Google Apps Script în „Setare Gmail” mai jos.'
      }, 400);
    }
    const requested = body.allPending
      ? wl.testers.filter(t => t.status !== 'invited').map(t => t.email)
      : (Array.isArray(body.emails) ? body.emails.map(cleanEmail).filter(Boolean) : []);
    if (!requested.length) {
      return reply({ error: 'Niciun email selectat pentru trimitere.' }, 400);
    }
    const targetSet = new Set(requested.slice(0, 30));
    const sent = [];
    const failed = [];
    const now = Date.now();
    for (const t of wl.testers) {
      if (!targetSet.has(t.email)) continue;
      const msg = buildInviteEmail({ email: t.email, name: t.name, lang: t.lang });
      const res = await dispatchViaWebhook(mailer, {
        to: t.email,
        subject: msg.subject,
        textBody: msg.textBody,
        htmlBody: msg.htmlBody,
        fromName: 'FORJA · Early Access'
      }, fetchImpl);
      if (res.ok) {
        t.status = 'invited';
        t.invitedAt = now;
        sent.push(t.email);
      } else {
        failed.push({ email: t.email, error: res.error });
      }
    }
    if (sent.length) await saveWaitlist(env, wl);
    return reply({
      ok: failed.length === 0 || sent.length > 0,
      sent,
      failed,
      testers: wl.testers
    });
  }

  return reply({ error: 'Not found' }, 404);
}
