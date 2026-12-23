import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';

const origin = 'http://localhost:8091';
const url = 'https://example.org/learn?chapter=1&part=2#design';
const create = body => fetch(origin + '/api/links', {
  method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body)
});
const alias = 'check-' + randomUUID().slice(0, 12);
const race = await Promise.all(Array.from({length: 8}, () => create({ url, alias, expiresInDays: 1 })));
assert.equal(race.filter(r => r.status === 201).length, 1);
assert.equal(race.filter(r => r.status === 409).length, 7);
const saved = await race.find(r => r.ok).json();
assert.equal(saved.shortUrl, origin + '/' + alias);
assert.ok(Date.parse(saved.expiresAt) > Date.now());
for (let n = 0; n < 4; n++) {
  const redirect = await fetch(saved.shortUrl, {redirect: 'manual'});
  assert.equal(redirect.status, 302);
  assert.equal(redirect.headers.get('location'), url);
  assert.equal(redirect.headers.get('cache-control'), 'no-store');
  assert.equal(redirect.headers.get('referrer-policy'), 'no-referrer');
}
const qr = await fetch(origin + '/api/links/' + alias + '/qr');
assert.equal(qr.status, 200);
assert.equal(qr.headers.get('content-type'), 'image/png');
assert.equal(Buffer.from(await qr.arrayBuffer()).readUInt32BE(), 0x89504e47);
for (const invalid of ['javascript:void(0)', 'http://127.0.0.1', 'https://foo:secret@example.org', 'file:///etc/hosts']) {
  assert.equal((await create({url:invalid})).status, 400);
}
for (const bad of [{alias:'api'},{alias:'a b'},{expiresInDays:-1}]) {
  assert.equal((await create({url,...bad})).status, 400);
}
assert.equal((await fetch(origin + '/missing-' + alias)).status, 404);
assert.equal((await create({url:'x'.repeat(15000)})).status,413);
console.log('Passed alias race, redirects, headers, expiry input, QR, invalid URLs, 404 and payload limits.');
