// Ce que partagent la page du PC et celle d'un autre téléphone.
const $ = id => document.getElementById(id);
const esc = s => String(s).replace(/[&<>"']/g, c => `&#${c.charCodeAt(0)};`);
const I = n => `<svg viewBox="0 0 24 24" aria-hidden="true">${ICONS[n] || ''}</svg>`;
const APPICON = `<svg class="app" viewBox="0 0 108 108" role="img" aria-label="Icône de Sindry Explorer"><g stroke="none"><path fill="#12202e" d="M0 0H108V108H0Z"/><path fill="#2b2f63" d="M0 43C18 30 36 50 56 41S90 25 108 34V108H0Z"/><path fill="#1b5560" d="M0 60C20 48 38 69 60 58S92 47 108 55V108H0Z"/><path fill="#10262f" d="M0 77C22 66 42 86 64 76S94 66 108 73V108H0Z"/></g><path d="M32 71V39a4 4 0 0 1 4-4h11l6 7h19a4 4 0 0 1 4 4v25a4 4 0 0 1-4 4H36a4 4 0 0 1-4-4Z" stroke="#fff" stroke-width="4.5"/><path d="M44 60h17m-6-7 7 7-7 7" stroke="#ffc42e" stroke-width="4.5"/></svg>`;
const KINDS = {
  image: ['image', 'Image', 'jpg jpeg png webp gif bmp heic heif avif'], video: ['film', 'Vidéo', 'mp4 mkv webm avi mov 3gp m4v'], audio: ['music', 'Audio', 'mp3 flac ogg opus m4a aac wav amr'],
  pdf: ['file-text', 'PDF', 'pdf'], text: ['file-code', 'Texte', 'txt md log json xml csv ini cfg conf yml yaml toml properties sh bat ps1 py js ts css html htm kt java c h cpp sql srt gradle'],
  zip: ['file-archive', 'Archive', 'zip 7z rar tar gz tgz bz2 xz txz jar cbz'], apk: ['package', 'Application', 'apk apks xapk'], swf: ['zap', 'Animation Flash', 'swf'],
  doc: ['file-text', 'Document', 'doc docx odt rtf xls xlsx ods ppt pptx odp epub'], other: ['file', 'Fichier', ''],
};
const ENDS = {};
Object.keys(KINDS).forEach(k => KINDS[k][2].split(' ').forEach(e => { ENDS[e] = k; }));
const kind = f => f.d ? 'dir' : (f.n.includes('.') && ENDS[f.n.split('.').pop().toLowerCase()]) || 'other';
const icon = f => f.d ? 'folder' : KINDS[kind(f)][0];
const typeName = f => f.d ? 'Dossier' : KINDS[kind(f)][1];
const size = b => { if (b < 0) return ''; if (b < 1000) return b + ' o'; const u = ['Ko', 'Mo', 'Go', 'To']; let i = -1; while (b >= 999.5 && i < 3) { b /= 1000; i++; } return (b < 9.95 ? b.toFixed(1).replace('.', ',') : Math.round(b)) + ' ' + u[i]; };
const day = t => t > 0 ? new Date(t).toLocaleString('fr-FR', { dateStyle: 'short', timeStyle: 'short' }) : '';
const count = n => n === 0 ? 'Vide' : n > 1 ? `${n} éléments` : '1 élément';
const Q = o => '?' + Object.entries(o).filter(([, v]) => v !== undefined && v !== null).flatMap(([k, v]) => [].concat(v).map(x => k + '=' + encodeURIComponent(x))).join('&');

let onClosed = () => {};
async function api(path, body) {
  let r;
  try { r = await fetch(path, { method: body === undefined ? 'GET' : 'POST', headers: { 'X-Explorer': '1' }, body: body === undefined ? undefined : JSON.stringify(body) }); } catch { throw new Error('Le téléphone ne répond plus'); }
  const data = await r.json().catch(() => ({}));
  if (r.status === 401 && path !== '/api/login') onClosed(data.error);
  if (!r.ok) throw Object.assign(new Error(data.error || 'Erreur ' + r.status), { status: r.status, wait: data.wait, blocked: data.blocked });
  return data;
}
// Une demande avec sa progression ; fetch ne sait pas la donner. Sans nouvelle depuis 25 s, la ligne est coupée.
function put(url, body, onProgress, box = {}) {
  return new Promise((yes, no) => {
    const x = new XMLHttpRequest(), all = box.xhrs = box.xhrs || new Set(); all.add(x);
    let timer; const alive = () => { clearTimeout(timer); timer = setTimeout(() => x.abort(), 25000); }, end = f => v => { clearTimeout(timer); all.delete(x); f(v); }, ok = end(yes), ko = end(no);
    x.open('PUT', url); x.setRequestHeader('X-Explorer', '1');
    x.upload.onprogress = e => { alive(); if (onProgress) onProgress(e.loaded); };
    x.onload = () => { let d = {}; try { d = JSON.parse(x.responseText); } catch { } x.status < 300 ? ok(d) : ko(Object.assign(new Error(d.error || 'Erreur ' + x.status), { status: x.status })); };
    x.onerror = x.onabort = () => ko(new Error('Le téléphone ne répond plus'));
    alive(); x.send(body);
  });
}

/* Envois : par morceaux, chacun avec son empreinte. Un morceau perdu ou abîmé repart seul. */
const PIECE = 4 * 1024 * 1024, LANES = 3;
const hex = b => Array.from(new Uint8Array(b), x => x.toString(16).padStart(2, '0')).join('');
const print = async b => window.crypto && crypto.subtle ? hex(await crypto.subtle.digest('SHA-256', b)) : slowPrint(b);
// Sans HTTPS, les navigateurs ne prêtent pas leur calcul d'empreinte : il se fait à côté, sans figer la page.
const helpers = [];
function slowPrint(b) {
  const h = helpers.length < LANES ? helpers[helpers.push({ w: new Worker('/web/print.js'), n: 0 }) - 1] : helpers.reduce((x, y) => y.n < x.n ? y : x); h.n++;
  return new Promise((yes, no) => { const c = new MessageChannel(); c.port1.onmessage = e => { h.n--; c.port1.close(); yes(e.data); }; h.w.onerror = () => no(new Error('Ce navigateur ne sait pas vérifier les fichiers')); h.w.postMessage(b, [c.port2]); });
}
// Une coupure du Wi-Fi ne perd rien : la même demande repart, et le téléphone sait s'il l'a déjà faite.
async function insist(box, ask) {
  let since = 0, bad = 0;
  for (;;) {
    if (box.stop) throw new Error('Arrêté');
    try { const r = await ask(); if (since) box.cut(false); return r; } catch (e) {
      if (box.stop) throw new Error('Arrêté');
      if ((e.status === 422 || e.status === 409 && box.lanes) && ++bad < 6) continue;
      if (e.status) throw e;
      since = since || Date.now(); if (Date.now() - since > 180000) throw Object.assign(new Error('Le téléphone ne répond plus'), { lost: true });
      box.cut(true); await new Promise(r => setTimeout(r, 1500));
    }
  }
}
// job : file, one(suite) pour l'adresse d'un petit fichier, many et body pour ouvrir un gros.
async function sendOne(job, box, tick) {
  const f = job.file, u = hex(crypto.getRandomValues(new Uint8Array(16)));
  if (f.size <= PIECE) { const b = await f.arrayBuffer(), h = await print(b); return insist(box, () => put(job.one({ h, u }), b, n => tick(Math.min(n, f.size)), box)); }
  const way = await insist(box, () => api(job.many, { ...job.body, s: f.size, t: f.lastModified, u })); if (way.skipped) return way;
  const sent = {}, mine = Object.assign(Object.create(box), { lanes: true }); let next = 0, fail = null;
  const lane = async () => {
    while (!fail && next < f.size) {
      const at = next, b0 = f.slice(at, next = Math.min(f.size, at + PIECE));
      try { const b = await b0.arrayBuffer(), h = await print(b); await insist(mine, () => put('/up/piece' + Q({ id: way.id, at, h }), b, n => { sent[at] = Math.min(n, b.byteLength); tick(Object.values(sent).reduce((x, y) => x + y, 0)); }, box)); } catch (e) { fail = fail || e; }
    }
  };
  await Promise.all([lane(), lane()]);
  if (fail) { api('/up/drop' + Q({ id: way.id }), {}).catch(() => { }); throw fail; }
  tick(f.size, true); return insist(box, () => api('/up/end' + Q({ id: way.id }), {}));
}
// Plusieurs fichiers ensemble. show(état) est appelé au plus dix fois par seconde.
async function sendAll(jobs, box, show) {
  const S = { sum: jobs.reduce((a, j) => a + j.file.size, 0) || 1, done: 0, sent: 0, bad: [], now: new Map(), speed: 0, cut: false, left: jobs.length }, seen = [];
  let shown = 0, over = null; box.cut = on => { S.cut = on; paint(true); };
  const paint = force => { const t = Date.now(); if (!force && t - shown < 100) return; shown = t; const all = S.done + [...S.now.values()].reduce((a, x) => a + x.n, 0); S.all = Math.min(all, S.sum); seen.push([t, all]); while (seen.length > 2 && t - seen[0][0] > 3000) seen.shift(); const d = t - seen[0][0]; S.speed = d > 400 ? Math.max(0, (all - seen[0][1]) / d * 1000) : 0; show(S); };
  const queue = jobs.slice(), lane = async () => {
    for (let j; !box.stop && !over && (j = queue.shift());) {
      S.now.set(j, { n: 0, check: false }); paint(true);
      try { const r = await sendOne(j, box, (n, check) => { S.now.set(j, { n, check: !!check }); paint(check); }); if (!r.skipped) S.sent++; } catch (e) { if (!box.stop) S.bad.push([j, e]); if (e.status === 507 || e.status === 401 || e.lost) over = e; }
      S.now.delete(j); S.done += j.file.size; S.left--; paint(true);
    }
  };
  await Promise.all(Array.from({ length: LANES }, lane)); return S;
}
function wear(s) {
  document.body.dataset.style = s.style;
  Object.entries(s.vars || {}).forEach(([k, v]) => document.documentElement.style.setProperty('--' + k, v));
}
