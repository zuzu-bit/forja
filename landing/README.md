# FORJA 5.9 — Pagina Oficială de Prezentare & Early Access (`forja-9i7.pages.dev`)

Acest director conține întreaga pagină oficială de prezentare **FORJA 5.9** (RO / EN), publicată automat pe Cloudflare Pages la:

- **URL Live:** https://forja-9i7.pages.dev/
- **Workflow CI/CD:** [`.github/workflows/pages-deploy.yml`](../.github/workflows/pages-deploy.yml) (orice push pe `main` în `landing/**` publică automat versiunea nouă pe `forja-9i7.pages.dev`).

## Structură

- `index.html` — Pagina principală FORJA 5.9 (Hero, Noutățile 5.9 Telefon + Laptop, Cele 8 Module 3D, Simulatorul celor 14 Misiuni, Cazarma interactivă cu 14 grade și 31 piese de echipament, secțiunea **Early Access VIP · 30 Zile Premium Gratuit prin Google Play**).
- `css/style.css` — Tema vizuală *Night Forge* (`#0a0b09`, olive `#8ea26f`, gold `#f5c66a`, Barlow Condensed + IBM Plex Mono).
- `js/main.js` — Dicționar bilingv RO/EN, fizică 3D pentru telefoane, garderoba Casca, QR Google Play Pass și formularul conectat la `POST /v2/public/trial-signup` + contorul live de locuri `GET /v2/public/trial-spots`.
- `js/forge.js` & `js/qr.js` — Particulele forjei pe canvas și generatorul local SVG QR.
- `img/` & `videos/` — Toate ilustrațiile echipamentului Casca și capturile video ale modulelor.
- `_redirects` — Redirecționare de compatibilitate `/forja.apk` către ultimul release GitHub (`apk-latest`).
