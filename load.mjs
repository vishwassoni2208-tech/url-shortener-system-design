// Local Docker only. Never follow redirects or send traffic to the linked sites.
import {performance} from 'node:perf_hooks';
import {setTimeout as sleep} from 'node:timers/promises';
const base = 'http://localhost:8091';
const rounds = 30, period = 20;
const urls = [];
const reads = [], writes = [], failures = [];
const write = async (round, sample = true) => {
  const start = performance.now();
  const url = 'https://example.org/article/' + round;
  const r = await fetch(base + '/api/links', {
    method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({url,expiresInDays:1})
  });
  if (r.status !== 201) throw Error('Create returned ' + r.status);
  const {code} = await r.json();
  urls.push({code, url});
  if (sample) writes.push(performance.now()-start);
};
const read = async i => {
  const {code,url} = urls[i % urls.length];
  const start = performance.now();
  const r = await fetch(base + '/' + code, {redirect:'manual'});
  if (r.status !== 302 || r.headers.get('location') !== url) throw Error('Incorrect redirect ' + r.status);
  await r.arrayBuffer();
  reads.push(performance.now()-start);
};
await write('warmup',false);
const pending = [];
const started = performance.now();
for (let n = 0; n < rounds*101; n++) {
  const delay = started + n*period - performance.now();
  if (delay > 0) await sleep(delay);
  const op = n%101 === 0 ? write(n/101) : read(n);
  pending.push(op.catch(e => failures.push(e.message)));
}
await Promise.all(pending);
const elapsed = (performance.now() - started)/1000;
function summary(samples) {
  samples.sort((a,b)=>a-b);
  const percentile = p => Number(samples[Math.ceil(samples.length*p)-1]?.toFixed(2));
  return {count:samples.length,p50ms:percentile(.5),p95ms:percentile(.95),p99ms:percentile(.99)};
}
console.log(JSON.stringify({elapsedSec:+elapsed.toFixed(2),qps:+(pending.length/elapsed).toFixed(2),
  reads:summary(reads),writes:summary(writes),errors:failures.length,examples:failures.slice(0,3)},null,2));
if(failures.length) process.exitCode=1;
