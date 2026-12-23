// Run only against this project's local Docker Compose stack.
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import { setTimeout as sleep } from 'node:timers/promises';
import assert from 'node:assert/strict';

// Keep the event loop running so idle HTTP connections can close during restarts.
const run = promisify(execFile);
const compose = (...args) => run('docker', ['compose', ...args]);
const base = 'http://localhost:8091';
const url = 'https://example.org/availability';
const create = () => fetch(base + '/api/links', {
  method:'POST', headers:{'Content-Type':'application/json'}, body:JSON.stringify({url, expiresInDays:1})
});
const response = await create();
assert.equal(response.status, 201);
const {shortUrl} = await response.json();
assert.equal(new URL(shortUrl).origin, base);
async function checkRedirect() {
  const result = await fetch(shortUrl, {redirect:'manual',signal:AbortSignal.timeout(3000)});
  assert.equal(result.status,302);
  assert.equal(result.headers.get('location'),url);
}
for (let i = 0; i < 6; i++) await checkRedirect();
try {
  await compose('stop','api2');
  await sleep(5200); // Allow HAProxy to mark the stopped process down.
  for (let i = 0; i < 100; i++) await checkRedirect();
  assert.equal((await create()).status,201);
  console.log('Single replica after health checks: 100/100 redirects and one new write passed.');
  await compose('stop','db');
  for (let i = 0; i < 20; i++) await checkRedirect();
  assert.equal((await create()).status,503);
  console.log('Database offline: 20/20 warm redirects passed. A new write returned 503.');
} finally {
  await compose('up','-d','--no-build','--wait','--wait-timeout','120');
}
await checkRedirect();
assert.equal((await create()).status,201);
console.log('Both application instances and PostgreSQL restored. Reads and writes passed.');
