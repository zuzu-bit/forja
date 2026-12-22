// Unelte comune adaptoarelor AI: erori tipizate (fără chei în mesaj), fetch cu timeout, base64 pe Workers.

export class AiError extends Error {
  /** kind: network | http | json | empty | unsupported | blocked | budget; fatal = 429/401/403: routerul sare restul modelelor furnizorului
   *  (excepție: 429 la un furnizor cu `perModelQuota`, ca Gemini, unde fiecare model are cota lui → doar următorul model). */
  constructor(message, { provider = "", model = "", status = 0, kind = "http", fatal = false } = {}) {
    super(message);
    this.name = "AiError";
    this.provider = provider; this.model = model; this.status = status; this.kind = kind; this.fatal = fatal;
  }
}

export const errorText = (e) => String(e && e.message ? e.message : e).slice(0, 200);

/** Rulează o operație (fetch + citirea corpului) sub un plafon dur de timp real (AbortController + Promise.race), curățând timerul la final. */
export async function withTimeoutSignal(timeoutMs, run) {
  const ms = Math.max(1000, Number(timeoutMs) || 60000);
  const ctrl = new AbortController();
  let timer = null;
  const timeoutPromise = new Promise((_, reject) => {
    timer = setTimeout(() => {
      try { ctrl.abort(); } catch (_) { }
      reject(new AiError(`rețea: timeout după ${Math.round(ms / 1000)} s`, { kind: "network" }));
    }, ms);
  });
  try {
    return await Promise.race([run(ctrl.signal), timeoutPromise]);
  } catch (e) {
    if (e instanceof AiError) throw e;
    throw new AiError("rețea: " + errorText(e), { kind: "network" });
  } finally {
    if (timer !== null) clearTimeout(timer);
  }
}

/** Cere `fetch` din globalThis la fiecare apel — testele îl înlocuiesc. Timeout dur prin AbortController + Promise.race. */
export async function fetchWithTimeout(url, init, timeoutMs) {
  return withTimeoutSignal(timeoutMs, (signal) => globalThis.fetch(url, { ...init, signal }));
}

/** POST JSON → JSON; pe !ok aruncă AiError cu status (corpul răspunsului nu ajunge în mesaj: poate conține ecouri ale cererii). */
export async function postJson(url, headers, body, timeoutMs, provider, model) {
  try {
    return await withTimeoutSignal(timeoutMs, async (signal) => {
      const resp = await globalThis.fetch(url, { method: "POST", headers: { "content-type": "application/json", ...headers }, body: JSON.stringify(body), signal });
      if (!resp.ok) {
        const status = resp.status;
        throw new AiError(`${provider} a răspuns cu ${status}`, { provider, model, status, kind: "http", fatal: status === 429 || status === 401 || status === 403 });
      }
      try { return await resp.json(); } catch (_) {
        if (signal.aborted) throw new AiError(`rețea: timeout după ${Math.round(Math.max(1000, Number(timeoutMs) || 60000) / 1000)} s`, { provider, model, kind: "network" });
        throw new AiError(`${provider}: răspuns care nu e JSON`, { provider, model, kind: "json" });
      }
    });
  } catch (e) { e.provider = provider; e.model = model; throw e; }
}

export function bytesToB64(bytes) {
  const u8 = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes);
  let binary = "";
  for (let i = 0; i < u8.length; i += 0x8000) binary += String.fromCharCode.apply(null, u8.subarray(i, i + 0x8000));
  return btoa(binary);
}

export function b64ToBytes(b64) {
  const bin = atob(String(b64 || "").replace(/\s+/g, ""));
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

/** Dimensiunea decodată (octeți) a unui șir base64, fără a-l decoda. */
export function b64Size(b64) {
  const s = String(b64 || "");
  if (!s) return 0;
  const pad = s.endsWith("==") ? 2 : s.endsWith("=") ? 1 : 0;
  return Math.floor((s.length * 3) / 4) - pad;
}

export const looksLikeB64 = (s) => typeof s === "string" && s.length >= 16 && /^[A-Za-z0-9+/=]+$/.test(s.slice(0, 512));

/** Rândurile „[eticheta]” + imagine, ca modelul să știe care poză e care. */
export const labelText = (item, fallback) => (item && item.label ? `[${String(item.label).slice(0, 80)}]` : fallback);

/**
 * Cheia unui furnizor, curățată: secretele lipite în GitHub vin uneori cu spații, linii noi sau ghilimele în jur,
 * iar furnizorul răspunde 401 fără să spună de ce. Întoarce "" când lipsește. Valoarea nu ajunge niciodată în jurnal.
 */
export function readKey(env, name) {
  const raw = env && typeof env[name] === "string" ? env[name] : "";
  return raw.trim().replace(/^["'`]+|["'`]+$/g, "").trim();
}

// ── Cache mic, cu termen, pentru liste de modele și verificări de chei: KV (env.AI_BUDGET) sau R2 (env.RECORDS), cu ttl în
// metadate (purgeExpired din worker.js șterge obiectele R2 expirate). Erorile de stocare nu opresc nimic: cache-ul e o scurtătură.
const cacheStore = (env) => (env?.AI_BUDGET && typeof env.AI_BUDGET.get === "function" ? { kind: "kv", s: env.AI_BUDGET } : env?.RECORDS && typeof env.RECORDS.get === "function" ? { kind: "r2", s: env.RECORDS } : null);
/** Obiectul salvat sub `key` dacă e mai nou decât ttl-ul lui; altfel null. */
export async function readCached(env, key) {
  const store = cacheStore(env);
  if (!store) return null;
  try {
    let text, at = 0, ttl = 0;
    if (store.kind === "kv") text = await store.s.get(key);
    else {
      const o = await store.s.get(key);
      if (!o) return null;
      text = await o.text();
      at = Number(o.customMetadata?.at) || 0; ttl = Number(o.customMetadata?.ttl) || 0;
    }
    if (!text) return null;
    const data = JSON.parse(text);
    const savedAt = Number(data?.at) || at;
    const life = Number(data?.ttl) || ttl;
    if (savedAt && life && Date.now() - savedAt > life) return null;
    return data;
  } catch (_) { return null; }
}
/** Salvează `data` (obiect) sub `key` cu termenul `ttlMs`; `at` și `ttl` intră și în obiect, ca KV și R2 să se poarte la fel. */
export async function writeCached(env, key, data, ttlMs) {
  const store = cacheStore(env);
  if (!store) return false;
  const at = Date.now();
  const body = JSON.stringify({ ...data, at, ttl: ttlMs });
  try {
    if (store.kind === "kv") await store.s.put(key, body, { expirationTtl: Math.max(60, Math.ceil(ttlMs / 1000)) });
    else await store.s.put(key, body, { httpMetadata: { contentType: "application/json" }, customMetadata: { at: String(at), ttl: String(ttlMs) } });
    return true;
  } catch (_) { return false; }
}
