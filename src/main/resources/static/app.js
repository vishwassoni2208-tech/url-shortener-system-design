'use strict';

const el = id => document.getElementById(id);
const editor = el('editor');
const url = el('destination');
const alias = el('alias');
const expiry = el('expire');
const submit = el('submit');
const key = 'linksmith.recent.v1';
let asQR = false;
let pending = false;
let toastTimer;
let historyList = readHistory();

function readHistory() {
  try {
    const rows = JSON.parse(localStorage.getItem(key) || '[]');
    return rows.filter(row => /^[a-zA-Z0-9_-]{3,32}$/.test(row.code)
      && row.shortUrl === location.origin + '/' + row.code && typeof row.destination === 'string').slice(0, 20);
  } catch { return []; }
}

function remember(rows) {
  historyList = rows.slice(0, 20);
  try { localStorage.setItem(key, JSON.stringify(historyList)); }
  catch { announce('History is only available until you close this page.'); }
}

function announce(message) {
  const toast = el('toast');
  const parent = document.querySelector('dialog[open]') || document.body;
  parent.append(toast);
  toast.textContent = message;
  toast.classList.add('show');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => toast.classList.remove('show'), 2600);
}

async function copy(text) {
  try {
    await navigator.clipboard.writeText(text);
    announce('Link copied');
  } catch {
    window.prompt('Copy this link', text);
  }
}

function mode(qr) {
  asQR = qr;
  el('shortMode').setAttribute('aria-pressed', String(!qr));
  el('qrMode').setAttribute('aria-pressed', String(qr));
  submit.querySelector('span').textContent = qr ? 'Create QR code' : 'Shorten link';
  submit.querySelector('use').setAttribute('href', qr ? '#qr' : '#magic');
}

el('shortMode').onclick = () => mode(false);
el('qrMode').onclick = () => mode(true);
el('prefix').textContent = location.host + '/';
el('clipboard').onclick = async () => {
  url.focus();
  try {
    const value = (await navigator.clipboard.readText()).trim();
    if (!value) throw Error();
    url.value = value;
    el('notice').textContent = '';
  } catch { announce('Paste a URL directly into the field.'); }
};

function customize(open) {
  el('extra').classList.toggle('open', open);
  el('custom').setAttribute('aria-expanded', String(open));
  alias.disabled = !open;
  if (open) alias.focus();
  else alias.value = '';
}
el('custom').onclick = () => customize(alias.disabled);
expiry.onchange = () => {
  el('expiryText').textContent = expiry.value ? expiry.selectedOptions[0].text : 'Set expiry';
  expiry.parentElement.classList.toggle('active', !!expiry.value);
};
editor.oninput = () => { el('notice').textContent = ''; };

function showQR(show) {
  el('codeBox').hidden = el('save').hidden = !show;
  el('showQR').hidden = show;
  if (show) el('qrImage').src = el('save').href;
}
el('showQR').onclick = () => showQR(true);
el('qrImage').onerror = () => {
  showQR(false);
  announce('QR code unavailable. Try again in a minute.');
};
el('copyLink').onclick = () => copy(el('shortUrl').href);
el('again').onclick = () => {
  editor.reset();
  customize(false);
  expiry.onchange();
  el('result').hidden = true;
  editor.hidden = false;
  mode(false);
  url.focus();
};

function display(row, withQR) {
  editor.hidden = true;
  el('result').hidden = false;
  el('ready').textContent = withQR ? 'Your QR code is ready' : 'Your short link is ready';
  el('original').textContent = row.destination;
  el('shortUrl').textContent = el('shortUrl').href = row.shortUrl;
  el('save').href = '/api/links/' + row.code + '/qr';
  el('save').download = 'linksmith-' + row.code + '.png';
  showQR(withQR);
  el('ready').focus({preventScroll:true});
  if (withQR) el('result').scrollIntoView({block:'nearest', behavior:'auto'});
}

editor.onsubmit = async event => {
  event.preventDefault();
  if (pending) return;
  let raw = url.value.trim();
  const fail = (message, field) => {
    el('notice').textContent = message;
    field.focus();
  };
  if (!raw) return fail('Paste a destination URL first.', url);
  if (!/^[a-z][a-z0-9+.-]*:/i.test(raw)) raw = 'https://' + raw;
  if (!/^https?:\/\//i.test(raw) || /[\s\\]/.test(raw))
    return fail('Enter a website address such as https://example.org.', url);
  if (alias.value && !/^[a-zA-Z0-9_-]{3,32}$/.test(alias.value))
    return fail('Choose an alias with 3–32 letters, numbers, hyphens or underscores.', alias);
  const qr = asQR;
  const body = {url:raw, alias:alias.value || null, expiresInDays:Number(expiry.value) || null};
  pending = true;
  el('notice').textContent = '';
  submit.disabled = true;
  submit.querySelector('span').textContent = 'Creating…';
  try {
    const res = await fetch('/api/links', {method:'POST', headers:{'Content-Type':'application/json'},
      body:JSON.stringify(body), signal:AbortSignal.timeout(30000)});
    const data = await res.json();
    if (!res.ok) return fail(data.message || 'Please check your URL and try again.', res.status === 409 ? alias : url);
    remember([data, ...historyList.filter(r => r.code !== data.code)]);
    display(data, qr);
  } catch {
    fail('We could not reach Linksmith. Check your connection and try again.', url);
  } finally {
    pending = false;
    submit.disabled = false;
    mode(asQR);
  }
};

function renderHistory() {
  const list = el('recent');
  list.replaceChildren();
  if (!historyList.length) {
    const p = document.createElement('p');
    p.textContent = 'Your first short link will appear here.';
    list.append(p);
  }
  for (const row of historyList) {
    const expired = row.expiresAt && Date.parse(row.expiresAt) <= Date.now();
    const item = document.createElement('div');
    item.className = 'item';
    const info = document.createElement('div');
    const a = document.createElement('a');
    a.textContent = row.shortUrl;
    if (!expired) { a.href = row.shortUrl; a.target = '_blank'; a.rel = 'noopener noreferrer'; }
    const desc = document.createElement('small');
    desc.textContent = row.destination;
    info.append(a, desc);
    if (row.expiresAt) {
      const end = document.createElement('small');
      end.textContent = expired ? 'Expired' : 'Expires ' + new Date(row.expiresAt).toLocaleString('en');
      info.append(end);
    }
    item.append(info);
    if (!expired) {
      const copyBtn = document.createElement('button');
      copyBtn.textContent = 'Copy';
      copyBtn.onclick = () => copy(row.shortUrl);
      const qr = document.createElement('button');
      qr.textContent = 'QR';
      qr.onclick = () => { el('library').close(); display(row, true); };
      item.append(copyBtn, qr);
    }
    const remove = el('closeButton').content.firstElementChild.cloneNode(true);
    remove.className = 'remove';
    remove.setAttribute('aria-label', 'Remove ' + row.code + ' from history');
    remove.onclick = () => { remember(historyList.filter(r => r.code !== row.code)); renderHistory(); };
    item.append(remove);
    list.append(item);
  }
}
document.querySelectorAll('dialog').forEach(dialog => {
  const close = el('closeButton').content.firstElementChild.cloneNode(true);
  close.onclick = () => dialog.close();
  dialog.prepend(close);
  dialog.onclick = event => {
    const rect = dialog.getBoundingClientRect();
    if (event.target === dialog && (event.clientX < rect.left || event.clientX > rect.right
        || event.clientY < rect.top || event.clientY > rect.bottom)) dialog.close();
  };
});
document.querySelectorAll('[data-open]').forEach(button => {
  button.onclick = () => {
    if (button.dataset.open === 'library') renderHistory();
    el(button.dataset.open).showModal();
  };
});
window.addEventListener('storage', event => {
  if (event.key === key) { historyList = readHistory(); renderHistory(); }
});

async function checkHealth() {
  if (document.hidden) return;
  let up = false;
  try {
    const res = await fetch('/actuator/health/readiness', { signal:AbortSignal.timeout(5000) });
    up = res.ok && (await res.json()).status === 'UP';
  } catch { /* Keep the form usable during transient errors. */ }
  el('health').textContent = up ? 'Service online' : 'Service unavailable';
  el('health').classList.toggle('up', up);
}
checkHealth();
document.addEventListener('visibilitychange', checkHealth);
setInterval(checkHealth, 60000);
