import test from 'node:test';
import assert from 'node:assert/strict';
import { handleBookStore, forgetBook, defaultBookState } from './book-store.mjs';
import { readJSON } from './insights-store.mjs';

function memStorage() {
  const m = new Map();
  return {
    async get(k) { return m.get(k); },
    async put(k, v) { m.set(k, structuredClone(v)); },
    async delete(k) { return m.delete(k); },
  };
}

const req = (method, path, body) => new Request('https://forja.test' + path, {
  method,
  headers: body ? { 'content-type': 'application/json' } : {},
  body: body ? JSON.stringify(body) : undefined,
});

test('book-store: default empty book, add page, sanitize unsafe photo paths, save favorites & pact, forget wipes state', async () => {
  const s = memStorage();
  const r0 = await handleBookStore(req('GET', '/v2/book'), s, readJSON, 1000);
  assert.equal(r0.status, 200);
  assert.deepEqual(await r0.json(), defaultBookState());

  // Add a study page via POST /v2/book/page; external untrusted image URLs are stripped while internal /v2/mirror paths survive
  const r1 = await handleBookStore(req('POST', '/v2/book/page', {
    id: 'study_1',
    tpl: 'study',
    paper: 'dots',
    tag: 'CAIET CURS',
    title: 'Sinteză Analiză Matematică',
    story: 'Ideile principale din cursul de azi.',
    noteTitle: 'DE REȚINUT',
    noteBody: 'Teorema lui Lagrange și criteriul raportului.',
    photos: [
      { id: 'p1', path: '/v2/mirror/11111111-2222-3333-4444-555555555555/thumb', caption: 'Pagina 1 din caiet', tilt: -2 },
      { id: 'p2', path: 'https://evil.example/track.png', caption: 'External blocat' }
    ],
    stickers: [
      { uid: 's1', tone: 'amber', text: 'CASCA · GRAD SOLDAT', x: 64, y: 12, rot: -4 }
    ]
  }), s, readJSON, 2000);
  assert.equal(r1.status, 201);
  const b1 = await r1.json();
  assert.equal(b1.book.pages.length, 1);
  assert.equal(b1.page.photos[0].path, '/v2/mirror/11111111-2222-3333-4444-555555555555/thumb');
  assert.equal(b1.page.photos[1].path, '');
  assert.equal(b1.page.stickers.length, 1);

  // Save favorite meal & squad pact via PUT /v2/book without losing pages
  const r2 = await handleBookStore(req('PUT', '/v2/book', {
    title: 'Jurnalul Meu FORJA',
    favorites: [{ id: 'meal_1', name: 'Somon cu orez și avocado', kcal: 620, protein: 42, score: 9.2, photoPath: '/insights/api/ratie/photo/meal_1' }],
    pact: { id: 'pact_w1', friendName: 'Andrei', goalKind: 'focus', goalLabel: '3 sesiuni Focus săptămâna asta', target: 3, done: 1 }
  }), s, readJSON, 3000);
  assert.equal(r2.status, 200);
  const b2 = await r2.json();
  assert.equal(b2.title, 'Jurnalul Meu FORJA');
  assert.equal(b2.pages.length, 1);
  assert.equal(b2.favorites.length, 1);
  assert.equal(b2.pact.friendName, 'Andrei');

  // Delete page
  const r3 = await handleBookStore(req('DELETE', '/v2/book/page/study_1'), s, readJSON, 4000);
  assert.equal(r3.status, 200);
  const b3 = await r3.json();
  assert.equal(b3.deleted, true);
  assert.equal(b3.book.pages.length, 0);

  // Forget wipes all book state
  assert.equal(await forgetBook(s), 1);
  const r4 = await handleBookStore(req('GET', '/v2/book'), s, readJSON, 5000);
  assert.deepEqual(await r4.json(), defaultBookState());
});
