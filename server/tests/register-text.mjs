// Se încarcă înaintea testelor: `node --import ./tests/register-text.mjs --test …`
// Înregistrează text-loader.mjs (vezi acolo de ce) ca să funcționeze
// importurile `.txt` și în Node, nu doar în Workers.
import { register } from 'node:module';
register(new URL('./text-loader.mjs', import.meta.url));
