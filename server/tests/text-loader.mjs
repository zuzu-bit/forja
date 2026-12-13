// Node ESM loader: face importurile de `.txt` să returneze sursa ca
// string (default-export) — exact ca la Workers, unde esbuild inline-uzează
// `import x from './foo.txt'` ca text. Fără acest loader, Node ar arunca
// ERR_UNKNOWN_FILE_EXTENSION pentru orice fișier `.txt` importat (ex.
// vendor/mp4-muxer-*.mjs.txt din worker.js, sau *.js.txt din site-static.mjs).
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

export async function load(url, context, next) {
  if (url.endsWith('.txt')) {
    const source = readFileSync(fileURLToPath(url), 'utf8');
    return { format: 'module', shortCircuit: true, source: 'export default ' + JSON.stringify(source) + ';' };
  }
  return next(url, context);
}
