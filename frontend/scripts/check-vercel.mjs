// Runs before the Vercel build (vercel.json "buildCommand"). Stops a deploy whose rewrites
// still point at the placeholder, which would give a dashboard with no working API.
import { readFileSync } from 'node:fs';

const config = readFileSync(new URL('../vercel.json', import.meta.url), 'utf8');
if (config.includes('BACKEND_HOST')) {
  console.error('vercel.json: replace BACKEND_HOST with the backend\'s HTTPS host (docs/18-deployment.md).');
  process.exit(1);
}
