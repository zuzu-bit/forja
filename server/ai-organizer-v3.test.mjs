import test from "node:test";
import assert from "node:assert/strict";
import { route } from "./worker.js";
import { resetBudgetCache } from "./ai-router.mjs";
import { gemini } from "./ai-gemini.mjs";
import { WORKERS_VISION_MODELS } from "./ai-workers.mjs";
import { sanitizeClassify, sanitizePlan } from "./ai-organizer-v3.mjs";

const ok = (body, status = 200) => new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } });
const geminiReply = (obj) => ({ candidates: [{ content: { parts: [{ text: JSON.stringify(obj) }] }, finishReason: "STOP" }] });
const JPEG = "/9j/" + "A".repeat(200);

const GEMINI_LIST = {
  models: ["gemini-3.8-flash", "gemini-3.5-flash", "gemini-3.5-flash-lite", "gemini-3.1-pro-preview"].map((n) => ({
    name: "models/" + n,
    supportedGenerationMethods: ["generateContent"],
  })),
};

function mockFetch(handler) {
  const calls = [];
  globalThis.fetch = async (url, init = {}) => {
    if (String(url).includes("/v1beta/models?")) return ok(GEMINI_LIST);
    const body = init.body && typeof init.body === "string" ? JSON.parse(init.body) : init.body;
    calls.push({ url: String(url), body });
    return handler(String(url), body);
  };
  return calls;
}

function call(env, path, body) {
  const str = JSON.stringify(body);
  const req = new Request("https://api.forja.test" + path, {
    method: "POST",
    headers: { "content-type": "application/json", "content-length": String(new TextEncoder().encode(str).length) },
    body: str,
  });
  return route(req, env, new URL(req.url), null, async () => "user1");
}

test.beforeEach(() => resetBudgetCache());

test("v3 routing: organize-classify preferă gemini-3.8-flash; organize-plan și organize-refine preferă gemini-3.1-pro-preview → 3.8-flash; llava retras scos", async () => {
  assert.ok(!WORKERS_VISION_MODELS.includes("@cf/llava-hf/llava-1.5-7b-hf"), "llava 1.5 retras în nov 2026 trebuie eliminat");
  const env = { GEMINI_API_KEY: "g" };
  mockFetch(() => ok({}));
  const clsOrder = await gemini.models(env, { task: "organize-classify" });
  assert.equal(clsOrder[0], "gemini-3.8-flash");
  assert.equal(clsOrder[1], "gemini-3.5-flash", "al doilea flash complet înainte de flash-lite");

  const planOrder = await gemini.models(env, { task: "organize-plan" });
  assert.equal(planOrder[0], "gemini-3.1-pro-preview");
  assert.equal(planOrder[1], "gemini-3.8-flash");

  const refOrder = await gemini.models(env, { task: "organize-refine" });
  assert.equal(refOrder[0], "gemini-3.1-pro-preview");
});

test("POST /v1/organize/classify: separă facturi din WhatsApp, blochează trash pe acte/facturi și alege bestShot pe rafală", async () => {
  const calls = mockFetch(() =>
    ok(
      geminiReply({
        items: [
          { id: "w1", semanticTag: "Facturi", title: "Factură Enel!!", suggestedFolder: "Acte și Facturi", action: "trash", reason: "Factură pe WhatsApp!" },
          { id: "b1", semanticTag: "Familie", title: "Portret Bucegi", suggestedFolder: "Munte · Bucegi", action: "keep", reason: "Clar, ochi deschiși." },
          { id: "b2", semanticTag: "Accidental", title: "Portret mișcat", suggestedFolder: "De aruncat", action: "trash", reason: "Cadru secundar mișcat în rafală." },
        ],
        bestShots: [{ burstGroup: "raf1", keepId: "b1", reason: "Cea mai clară focalizare pe ochi." }],
      })
    )
  );

  const res = await call({ GEMINI_API_KEY: "g" }, "/v1/organize/classify", {
    userPrompt: "Separă actele și facturile din WhatsApp.",
    items: [
      { id: "w1", kind: "photo", name: "IMG-WA01.jpg", bucket: "WhatsApp Images", thumb: JPEG },
      { id: "b1", kind: "photo", name: "IMG_01.jpg", burstGroup: "raf1", localScore: 94, thumb: JPEG },
      { id: "b2", kind: "photo", name: "IMG_02.jpg", burstGroup: "raf1", localScore: 42, hints: ["blur"], thumb: JPEG },
    ],
  });

  assert.equal(res.status, 200);
  const out = await res.json();
  assert.equal(out.model, "gemini-3.8-flash");
  assert.ok(calls[0].url.includes("/gemini-3.8-flash:generateContent"));

  const factura = out.items.find((x) => x.id === "w1");
  assert.equal(factura.semanticTag, "Facturi");
  assert.equal(factura.action, "keep", "facturile sunt protejate împotriva trimiterii la coș");
  assert.ok(!factura.title.includes("!"), "fără semne de exclamare conform Tone.kt");

  const miscat = out.items.find((x) => x.id === "b2");
  assert.equal(miscat.action, "trash");
  assert.deepEqual(out.bestShots, [{ burstGroup: "raf1", keepId: "b1", reason: "Cea mai clară focalizare pe ochi." }]);
});

test("POST /v1/organize/plan & /refine: Gemini 3.1 Pro construiește și rafinează dosarele cu partiție completă peste toate grupurile", async () => {
  const groups = [
    { id: "g1", count: 14, bytes: 20_000_000, period: "oct 2026", semanticTag: "Facturi", defaultName: "Facturi", sampleTitles: ["Enel", "RCA"] },
    { id: "g2", count: 86, bytes: 412_000_000, period: "oct 2026", semanticTag: "Călătorii", defaultName: "Munte · Bucegi", sampleTitles: ["Creastă"] },
    { id: "g3", count: 118, bytes: 590_000_000, period: "nov 2026", semanticTag: "Călătorii", defaultName: "Viena · nov 2026", sampleTitles: ["Centru"] },
    { id: "g4", count: 28, bytes: 120_000_000, period: "aug 2026", semanticTag: "Dublură", defaultName: "De aruncat", canTrash: true, sampleTitles: ["Copie"] },
  ];

  const calls = mockFetch(() =>
    ok(
      geminiReply({
        folders: [
          { name: "Acte și Facturi", badge: "EXTRAS", category: "Acte", action: "keep", rationale: "RCA și facturi extrase din chat.", groupIds: ["g1"] },
          { name: "Vacanțe · 2026", badge: "CĂLĂTORII", category: "Călătorii", action: "keep", rationale: "Bucegi și Viena unite conform cererii.", groupIds: ["g2", "g3"] },
          // intenționat lăsăm g4 afară ca să testăm că sanitizePlan nu pierde niciun grup!
        ],
        summary: "Toate călătoriile au fost unite.",
      })
    )
  );

  const planRes = await call({ GEMINI_API_KEY: "g" }, "/v1/organize/plan", {
    groups,
    userPrompt: "Unește toate călătoriile în Vacanțe 2026",
  });
  assert.equal(planRes.status, 200);
  const planOut = await planRes.json();
  assert.equal(planOut.model, "gemini-3.1-pro-preview");
  assert.ok(calls[0].url.includes("/gemini-3.1-pro-preview:generateContent"));

  const allAssigned = planOut.folders.flatMap((f) => f.groupIds).sort();
  assert.deepEqual(allAssigned, ["g1", "g2", "g3", "g4"], "niciun grup nu se pierde și niciunul nu apare de două ori");
  const vacante = planOut.folders.find((f) => f.name === "Vacanțe · 2026");
  assert.equal(vacante.count, 204);

  // Testăm și /v1/organize/refine
  const refRes = await call({ GEMINI_API_KEY: "g" }, "/v1/organize/refine", {
    groups,
    folders: planOut.folders,
    instruction: "Separă Viena de Bucegi",
  });
  assert.equal(refRes.status, 200);
  const refOut = await refRes.json();
  assert.equal(refOut.appliedInstruction, "Separă Viena de Bucegi");
});

test("sanitizeClassify & sanitizePlan: protecție împotriva ștergerii grupurilor mari sau a elementelor oarbe", () => {
  const c = sanitizeClassify(
    { items: [{ id: "x1", semanticTag: "Diverse", title: "Necunoscut", suggestedFolder: "Coș", action: "trash", reason: "Șterge" }] },
    [{ id: "x1", kind: "photo", name: "IMG_9.jpg", hints: [], text: "", thumb: null, pdf: null }]
  );
  assert.equal(c.items[0].action, "review", "fără miniatură/text/indiciu clar, trash este retrogradat la review");

  const p = sanitizePlan(
    { folders: [{ name: "Coș", category: "Călătorii", action: "trash", rationale: "Totul la gunoi", groupIds: ["big"] }] },
    [{ id: "big", count: 85, bytes: 1000, semanticTag: "Călătorii", defaultName: "Munte", canTrash: false, sampleTitles: [] }]
  );
  assert.equal(p.folders[0].action, "keep", "un eveniment cu 85 de poze nu poate fi marcat trash");
});

test("preferForTask: Gemini 4 gratuite (gemini-4-helium & gemini-4-hydrogen) au prioritate #1 peste gemini-3.8-flash la Inventar v3", async () => {
  const { preferForTask, rankGeminiModels } = await import("./ai-gemini.mjs");
  const liveModels = [
    "gemini-3.8-flash",
    "gemini-3.7-flash",
    "gemini-3.5-flash-lite",
    "gemini-3.1-pro-preview",
    "gemini-4-neon",
    "gemini-4-carbon",
    "gemini-4-helium",
    "gemini-4-hydrogen",
    "gemini-nano-banana-3",
  ].map((n) => ({ name: "models/" + n, supportedGenerationMethods: ["generateContent"] }));
  const ranked = rankGeminiModels(liveModels);
  assert.ok(!ranked.text.includes("gemini-nano-banana-3"), "nano-banana (generator de imagini) este exclus din lista de JSON/text");
  const visionOrder = preferForTask(ranked.text, { task: "organize-clusters-v3" });
  assert.deepEqual(visionOrder.slice(0, 4), ["gemini-4-helium", "gemini-3.8-flash", "gemini-3.7-flash", "gemini-4-hydrogen"]);
  const classifyOrder = preferForTask(ranked.text, { task: "organize-classify" });
  assert.deepEqual(classifyOrder.slice(0, 4), ["gemini-4-helium", "gemini-3.8-flash", "gemini-3.7-flash", "gemini-4-hydrogen"]);
  const planOrder = preferForTask(ranked.text, { task: "organize-plan" });
  assert.deepEqual(planOrder.slice(0, 4), ["gemini-4-hydrogen", "gemini-4-helium", "gemini-3.1-pro-preview", "gemini-3.8-flash"]);
});

test("sanitizePlan: blochează redenumirea halucinată în Acte și Facturi pe capturi fără acte și nu contopește Meme cu Capturi", () => {
  const groups = [
    { id: "g_scr", count: 8, bytes: 500, semanticTag: "Capturi utile", defaultName: "Capturi și Idei", canTrash: false, sampleTitles: ["Capturi și Idei", "Reels și articole salvate."] },
    { id: "g_meme", count: 2, bytes: 120, semanticTag: "Meme", defaultName: "Meme și Umor", canTrash: false, sampleTitles: ["Meme și Umor", "Glume cu studenți."] },
  ];
  const res = sanitizePlan(
    {
      folders: [
        { name: "Acte și Facturi", badge: "ACTE", category: "Acte", action: "keep", rationale: "Acte și facturi separate conform ordinului.", groupIds: ["g_scr", "g_meme"] },
      ],
    },
    groups
  );
  assert.equal(res.folders.length, 2, "Meme și Capturi rămân în două dosare distincte");
  const scr = res.folders.find((f) => f.groupIds.includes("g_scr"));
  const meme = res.folders.find((f) => f.groupIds.includes("g_meme"));
  assert.equal(scr.name, "Capturi și Idei", "fără acte reale în grup, numele halucinat Acte și Facturi este respins");
  assert.equal(scr.badge, "CAPTURI");
  assert.equal(meme.name, "Meme și Umor");
  assert.equal(meme.badge, "MEME");
});
