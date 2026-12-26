// Le bureau : fenêtres, menu et barre des tâches. Les fichiers restent sur le téléphone.
const pc = $('pc');
const P = { in: false, state: null, wins: [], z: 1, id: 1, clip: null, start: false, busy: 0 };
const W = id => P.wins.find(w => w.id === +id);
const el = w => pc.querySelector(`[data-win="${w.id}"]`);
const topWin = () => P.wins.filter(w => !w.min).sort((a, b) => b.z - a.z)[0];
const here = w => w.tabs[w.t];
const drive = d => P.state.drives.find(x => x.id === d);
const join = (p, n) => p ? p + '/' + n : n;
const parent = p => p.split('/').slice(0, -1).join('/');
const last = p => p.split('/').pop();
const title = l => last(l.p) || (drive(l.d) || {}).name || 'Débranché';
const canWrite = d => !P.state.readOnly && !(drive(d) || { readOnly: true }).readOnly;
const DRIVEICON = d => d === 'phone' ? 'smartphone' : d.startsWith('usb') ? 'usb' : d.startsWith('cloud') ? 'cloud' : 'server';
const btn = (a, t, c = '', i = '') => `<button class="btn ${c}" data-a="${a}">${i ? I(i) : ''}${t}</button>`;
const names = new Intl.Collator('fr', { numeric: true, sensitivity: 'base' });
const SORTS = { n: (a, b) => names.compare(a.n, b.n), d: (a, b) => a.t - b.t, t: (a, b) => names.compare(typeName(a), typeName(b)), s: (a, b) => a.s - b.s };

/* Messages, questions, progression */
let toastTimer;
function say(text, act) {
  const t = $('toast'); if (!t) return;
  t.textContent = text;
  if (act) { const b = document.createElement('button'); b.textContent = 'Annuler'; b.onclick = () => { t.classList.remove('go1'); act(); }; t.append(b); }
  t.classList.add('go1'); clearTimeout(toastTimer); toastTimer = setTimeout(() => t.classList.remove('go1'), act ? 6000 : 3200);
}
const oops = e => { if (P.in) say(e.message); };
function dialog(html, acts) {
  const d = document.createElement('div'); d.className = 'dlg'; d.innerHTML = `<div role="dialog" aria-modal="true">${html}</div>`;
  const act = async a => { if (a === 'close' || (await acts[a](d)) !== false) d.remove(); };
  d.onclick = e => { const b = e.target.closest('[data-a]'); if (b) act(b.dataset.a); };
  d.onkeydown = e => { e.stopPropagation(); if (e.key === 'Escape') d.remove(); if (e.key === 'Enter' && e.target.matches('input')) act('ok'); };
  pc.append(d); const i = d.querySelector('input') || d.querySelector('.btn'); i.focus();
  if (i.setSelectionRange && i.value) i.setSelectionRange(0, i.value.lastIndexOf('.') > 0 ? i.value.lastIndexOf('.') : i.value.length);
}
function strip(text, onStop) {
  const d = document.createElement('div'); d.className = 'xf';
  d.innerHTML = `<div class="l"><b></b><button class="wb" aria-label="Arrêter">${I('x')}</button></div><small></small><div class="meter"><i></i></div>`;
  d.querySelector('b').textContent = text; d.querySelector('button').onclick = onStop;
  let box = $('strips'); box.append(d); P.busy++;
  return { set: (part, note) => { d.querySelector('i').style.width = Math.round(part * 100) + '%'; d.querySelector('small').textContent = note; }, end: () => { d.remove(); P.busy--; } };
}
async function follow(j) {
  if (!j.end) {
    const s = strip(j.title, () => api('/api/cancel', { id: j.job }).catch(oops));
    try { while (!j.end) { await new Promise(r => setTimeout(r, 400)); j = { ...j, ...await api('/api/job' + Q({ id: j.job })) }; s.set(j.bytes ? j.done / j.bytes : 0, j.checking ? 'Vérification de la copie' : j.bytes ? `${size(j.done)} sur ${size(j.bytes)}` : j.name); } } finally { s.end(); }
  }
  reload(); if (j.error) throw new Error(j.error); return j;
}

function sending(total, onStop) {
  const d = document.createElement('div'); d.className = 'xf up'; d.innerHTML = `<div class="l"><b></b><button class="wb" aria-label="Arrêter">${I('x')}</button></div><small role="status"></small><div class="meter"><i></i></div><div class="fs"></div>`;
  d.querySelector('b').textContent = `Envoi de ${total}`; d.querySelector('button').onclick = onStop; $('strips').append(d); P.busy++; P.sending = true;
  return {
    set: S => {
      d.querySelector('small').textContent = S.cut ? 'Wi-Fi coupé, reprise automatique' : `${size(S.all)} sur ${size(S.sum)}${S.speed ? `, ${size(S.speed)}/s` : ''}${S.left > 1 ? `, encore ${S.left}` : ''}`;
      d.querySelector('.meter i').style.width = S.all / S.sum * 100 + '%';
      d.querySelector('.fs').innerHTML = [...S.now].map(([j, x]) => `<div><span>${esc(j.file.name)}</span><small>${x.check ? 'Vérification' : j.file.size ? Math.floor(x.n / j.file.size * 100) + ' %' : ''}</small></div>`).join('');
    }, end: () => { d.remove(); P.busy--; P.sending = !!pc.querySelector('.xf.up'); }
  };
}

/* Fenêtres */
function add(w) {
  const k = P.wins.length % 5, W0 = pc.clientWidth, H0 = pc.clientHeight - 56;
  w = { id: P.id++, w: Math.min(760, W0 - 40), h: Math.min(460, H0 - 30), x: 0, y: 0, z: ++P.z, sel: new Set(), hist: [], q: '', by: 'n', up: true, view: 'cols', ...w };
  w.x = w.x || Math.max(0, Math.min(W0 - w.w - 10, 122 + k * 46)); w.y = w.y || Math.max(0, Math.min(H0 - w.h - 10, 20 + k * 34));
  P.wins.push(w);
  const s = document.createElement('section'); s.className = 'win'; s.dataset.win = w.id; $('wins').append(s);
  place(w); w.file ? paintFile(w) : (paint(w), load(w)); bar(); return w;
}
function place(w) { const s = el(w); s.hidden = !!w.min; s.classList.toggle('max', !!w.max); Object.assign(s.style, { left: w.x + 'px', top: w.y + 'px', width: w.w + 'px', height: w.h + 'px', zIndex: w.z }); }
const front = w => { if (w !== topWin()) { w.z = ++P.z; el(w).style.zIndex = w.z; bar(); } };
function shut(w) {
  const go = () => { el(w).remove(); P.wins.splice(P.wins.indexOf(w), 1); bar(); };
  if (w.dirty) dialog(`<h3>Fermer sans enregistrer ?</h3><p class="p">Les changements de ${esc(w.file.n)} seront perdus.</p><div class="btns">${btn('yes', 'Fermer', 'del')}${btn('close', 'Annuler')}</div>`, { yes: go }); else go();
}
const caps = `<button class="wb" data-w="min" aria-label="Réduire">${I('minus')}</button><button class="wb" data-w="max" aria-label="Agrandir">${I('square')}</button><button class="wb x" data-w="close" aria-label="Fermer">${I('x')}</button>`;
const url = (w, f, x) => '/file' + Q({ d: here(w).d, p: join(here(w).p, f.n), ...x });

async function load(w) {
  const l = w.bin ? null : here(w), turn = w.turn = (w.turn || 0) + 1;
  try {
    const items = w.bin ? (await api('/api/bin')).items.map(i => ({ ...i, d: i.dir, drive: i.d })) : (await api('/api/list' + Q(l))).entries.filter(e => !e.n.startsWith('.'));
    if (turn !== w.turn) return; w.items = items; w.err = '';
  } catch (e) { if (turn !== w.turn) return; w.items = []; w.err = e.message; }
  if (!P.in || !P.wins.includes(w)) return;
  w.sel = new Set([...w.sel].filter(k => w.items.some(f => key(w, f) === k))); paint(w);
}
const reload = () => P.wins.forEach(w => { if (!w.file) load(w); });
const key = (w, f) => w.bin ? f.id : f.n;
const shown = w => { const k = w.kept, is = [w.items, w.q, w.by, w.up]; if (k && is.every((x, i) => x === k.is[i])) return k.list; const list = (w.items || []).filter(f => f.n.toLowerCase().includes(w.q.toLowerCase())).sort((a, b) => (b.d - a.d) || SORTS[w.by](a, b) * (w.up ? 1 : -1)); w.kept = { is, list }; return list; };
const chosen = w => (w.items || []).filter(f => w.sel.has(key(w, f)));
function face(w, f) {
  const k = kind(f), l = w.bin ? null : here(w);
  return `<span class="fi">${l && (k === 'image' || k === 'video' || k === 'apk') ? `<img loading="lazy" alt="" src="/thumb${Q({ d: l.d, p: join(l.p, f.n), t: f.t })}" data-i="${icon(f)}">` : I(icon(f))}</span>`;
}
function table(w, list) {
  const th = (k, t, c) => `<th class="${c}" aria-sort="${w.by === k ? (w.up ? 'ascending' : 'descending') : 'none'}"><button data-w="sort:${k}">${t}${w.by === k ? I(w.up ? 'chevron-up' : 'chevron-down') : ''}</button></th>`;
  return `<table class="tb"><thead><tr>${th('n', 'Nom', '')}${th('d', w.bin ? 'Supprimé' : 'Modifié', 'cd')}${th('t', 'Type', 'ct')}${th('s', 'Taille', 'num')}</tr></thead><tbody${list.length > MANY ? ' data-v' : ''}>${list.length > MANY ? '' : list.map(f => row(w, f)).join('')}</tbody></table>`;
}
const row = (w, f) => `<tr tabindex="0" ${mark(w, f)}><td title="${esc(w.bin ? 'Venait de ' + f.from : f.n)}"><span>${face(w, f)}<b>${esc(f.n)}</b></span></td><td class="cd">${day(f.t)}</td><td class="ct">${typeName(f)}</td><td class="num">${f.d ? '' : size(f.s)}</td></tr>`;
const cell = (w, f) => `<div tabindex="0" ${mark(w, f)}>${face(w, f)}<span>${esc(f.n)}</span></div>`;
// Un grand dossier ne met dans la page que ce qui se voit : le reste n'est que de la hauteur.
const MANY = 300;
function fill(w, top) {
  const s = el(w), box = s && s.querySelector('.wl'), v = box && box.querySelector('[data-v]'); if (!v) return;
  const list = shown(w), grid = w.view === 'grid', cols = grid ? Math.max(1, Math.floor((box.clientWidth - 24 + 8) / 100)) : 1, high = grid ? 128 : 37, lines = Math.ceil(list.length / cols), y = top === undefined ? box.scrollTop : top;
  const a = Math.max(0, Math.min(lines, Math.floor(y / high)) - 12), b = Math.min(lines, Math.ceil((y + box.clientHeight) / high) + 12), now = `${a} ${b} ${cols}`; if (v.dataset.v === now) return; v.dataset.v = now;
  const part = list.slice(a * cols, b * cols);
  if (grid) { v.style.gridTemplateColumns = `repeat(${cols},minmax(0,1fr))`; v.style.paddingTop = a * high + 8 + 'px'; v.style.paddingBottom = (lines - b) * high + 'px'; v.innerHTML = part.map(f => cell(w, f)).join(''); }
  else v.innerHTML = `<tr style="height:${a * high}px"></tr>${part.map(f => row(w, f)).join('')}<tr style="height:${(lines - b) * high}px"></tr>`;
}
const sized = new ResizeObserver(all => all.forEach(x => { const s = x.target.closest('[data-win]'), w = s && W(s.dataset.win); if (w) fill(w); }));
const cutting = (w, f) => P.clip && P.clip.move && !w.bin && P.clip.d === here(w).d && P.clip.ps.includes(join(here(w).p, f.n));
const mark = (w, f) => `data-f="${esc(key(w, f))}" draggable="${!w.bin}" class="${w.view === 'grid' ? 'cell' : ''} ${w.sel.has(key(w, f)) ? 'sel' : ''} ${cutting(w, f) ? 'cut' : ''}"`;
function tree(l) {
  const kids = P.kids && P.kids[l.d] || [];
  return P.state.drives.map(d => `<button class="tr ${l.d === d.id && !l.p ? 'on' : ''}" data-go="${esc(d.id)}|" data-dir>${I(DRIVEICON(d.id))}<span>${esc(d.name)}</span></button>${l.d === d.id ? kids.map(n => `<button class="tr sub ${l.p.split('/')[0] === n ? 'on' : ''}" data-go="${esc(d.id)}|${esc(n)}" data-dir>${I('folder')}${esc(n)}</button>`).join('') : ''}`).join('');
}
async function grow(d) { P.kids = P.kids || {}; if (P.kids[d]) return; P.kids[d] = []; try { P.kids[d] = (await api('/api/list' + Q({ d, p: '' }))).entries.filter(e => e.d && !e.n.startsWith('.')).map(e => e.n).sort(names.compare); P.wins.forEach(w => { if (!w.file && !w.bin && here(w).d === d) paint(w); }); } catch { } }

function paint(w) {
  const s = el(w); if (!s) return;
  const old = s.querySelector('.wl'), y = old && w.seen === (w.bin ? 'bin' : here(w).d + here(w).p) ? old.scrollTop : 0, typing = document.activeElement && document.activeElement.dataset.q === String(w.id) && document.activeElement.selectionStart;
  const l = w.bin ? null : here(w), ok = l && canWrite(l.d), k = w.sel.size, list = shown(w), steps = l ? l.p.split('/').filter(Boolean) : [];
  if (l) grow(l.d);
  const cb = (a, i, t, on = true, bare) => `<button class="cb" data-w="${a}" ${on ? '' : 'disabled'} ${bare ? `aria-label="${t}" title="${t}"` : ''}>${I(i)}${bare ? '' : t}</button>`;
  s.innerHTML = `<div class="wt" data-drag><div class="tabs">${w.bin ? '<div class="on"><button style="padding-right:12px">Corbeille</button></div>' : w.tabs.map((t, i) => `<div class="${i === w.t ? 'on' : ''}"><button data-w="tab:${i}">${esc(title(t))}</button><button class="x" data-w="untab:${i}" aria-label="Fermer l'onglet">${I('x')}</button></div>`).join('') + `<button class="x" data-w="newtab" aria-label="Nouvel onglet" style="padding:0 10px">${I('plus')}</button>`}</div>${caps}</div>
    ${w.bin ? `<div class="cmd">${cb('restore', 'undo-2', 'Remettre à sa place', k && !P.state.readOnly)}${cb('kill', 'x', 'Effacer', k && !P.state.readOnly)}${cb('empty', 'trash-2', 'Vider', list.length && !P.state.readOnly)}</div>` : `<div class="wn"><button class="ib" data-w="back" ${w.hist.length ? '' : 'disabled'} aria-label="Précédent">${I('arrow-left')}</button><button class="ib" data-w="up" ${l.p ? '' : 'disabled'} aria-label="Dossier parent">${I('arrow-up')}</button><div class="crumb"><button data-w="crumb:0">${esc((drive(l.d) || {}).name || 'Débranché')}</button>${steps.map((n, i) => `${I('chevron-right')}<button data-w="crumb:${i + 1}">${esc(n)}</button>`).join('')}</div><input data-q="${w.id}" placeholder="Filtrer" aria-label="Filtrer ce dossier" value="${esc(w.q)}"></div>
    <div class="cmd">${cb('new', 'folder-plus', 'Nouveau', ok)}${cb('upload', 'upload', 'Envoyer ici', ok)}${cb('dl', 'download', 'Télécharger', k)}${cb('copy', 'copy', 'Copier', k, 1)}${cb('cut', 'scissors', 'Couper', k && ok, 1)}${cb('paste', 'clipboard-paste', 'Coller', P.clip && ok, 1)}${cb('delete', 'trash-2', 'Supprimer', k && ok)}${cb('view', w.view === 'grid' ? 'table-2' : 'layout-grid', w.view === 'grid' ? 'Colonnes' : 'Grille')}</div>`}
    <div class="wm">${w.bin ? '' : `<nav class="tree">${tree(l)}</nav>`}<div class="wl" data-list>${!w.items ? '' : !list.length ? `<div class="empty">${I(w.err ? 'circle-alert' : w.bin ? 'trash-2' : 'folder-open')}${esc(w.err || (w.q ? 'Aucun fichier à ce nom.' : w.bin ? 'La corbeille est vide.' : 'Ce dossier est vide.'))}</div>` : w.view === 'grid' ? list.length > MANY ? '<div class="grid many" data-v></div>' : `<div class="grid">${list.map(f => cell(w, f)).join('')}</div>` : table(w, list)}</div></div>
    <div class="ws"><span>${w.items ? count(list.length) : 'Lecture'}</span>${k ? `<span>${count(k)}, ${size(chosen(w).reduce((a, f) => a + Math.max(0, f.s), 0))}</span>` : ''}${P.state.readOnly ? '<span style="margin-left:auto">Lecture seule</span>' : ''}</div><i class="rs" data-size></i>`;
  const box = s.querySelector('.wl'), i0 = w.show && list.findIndex(f => f.n === w.show), top = i0 > 0 ? Math.max(0, i0 * 37 - 100) : y; if (w.items) w.show = null;
  fill(w, top); box.scrollTop = top; if (box.querySelector('[data-v]')) { box.onscroll = () => fill(w); sized.disconnect(); P.wins.forEach(x => { const b = !x.file && el(x) && el(x).querySelector('.wl'); if (b) sized.observe(b); }); }
  w.seen = l ? l.d + l.p : 'bin';
  const c = s.querySelector('.crumb'); if (c) c.scrollLeft = 9999;
  if (typeof typing === 'number') { const i = s.querySelector('[data-q]'); i.focus(); i.setSelectionRange(typing, typing); }
}
async function paintFile(w) {
  const s = el(w), f = w.file, k = kind(f), src = url(w, f), ro = !canWrite(here(w).d);
  s.innerHTML = `<div class="wt" data-drag><span style="flex:1;padding:0 8px;font-weight:600;overflow:hidden;text-overflow:ellipsis;white-space:nowrap">${esc(f.n)}</span>${k === 'image' && w.peers && w.peers.length > 1 ? `<span class="nb">${w.peers.findIndex(x => x.n === f.n) + 1} sur ${w.peers.length}</span><button class="wb" data-w="turn:-1" aria-label="Photo précédente" title="Photo précédente">${I('arrow-left')}</button><button class="wb" data-w="turn:1" aria-label="Photo suivante" title="Photo suivante">${I('arrow-right')}</button>` : ''}${k === 'text' ? `<button class="cb" data-w="save" ${ro ? 'disabled' : ''}>${I('save')}Enregistrer</button>` : ''}<button class="wb" data-w="dl" aria-label="Télécharger" title="Télécharger">${I('download')}</button>${caps}</div><div class="${k === 'text' ? 'ed' : 'view'}"></div><i class="rs" data-size></i>`;
  const b = s.children[1], none = t => { b.className = 'empty'; b.style.flex = 1; b.innerHTML = `${I(icon(f))}${esc(t)}<div style="margin-top:14px">${btn('', 'Télécharger sur le PC', 'main', 'download').replace('data-a=""', 'data-w="dl"')}</div>`; };
  if (k === 'image') { const i = new Image(); i.alt = f.n; i.onerror = () => none('Ce navigateur ne lit pas cette image.'); i.src = src; b.append(i); }
  else if (k === 'video' || k === 'audio') { const v = document.createElement(k); v.controls = v.autoplay = true; v.onerror = () => none('Ce navigateur ne lit pas ce format.'); v.src = src; b.append(v); }
  else if (k === 'pdf') { const i = document.createElement('iframe'); i.title = f.n; i.src = src; b.append(i); }
  else if (k === 'swf') { try { await ruffle(); const p = window.RufflePlayer.newest().createPlayer(); b.append(p); (p.ruffle ? p.ruffle() : p).load({ url: src, allowNetworking: 'none', autoplay: 'on', letterbox: 'on' }); } catch { none('Le lecteur Flash ne démarre pas dans ce navigateur.'); } }
  else if (k === 'text') { try { const t = document.createElement('textarea'); t.readOnly = ro; t.spellcheck = false; t.setAttribute('aria-label', 'Contenu'); if (w.draft === undefined) { const r = await api('/text' + Q({ d: here(w).d, p: join(here(w).p, f.n) })); t.value = r.text; w.v = r.v; } else { t.value = w.draft; w.dirty = true; } t.oninput = () => { w.dirty = true; }; b.append(t); } catch (e) { none(e.message); } }
  else none('Pas d\'aperçu pour ce format.');
}
let flash;
const ruffle = () => flash = flash || new Promise((yes, no) => { let few = true; try { const g = document.createElement('canvas').getContext('webgl2'); few = g.getParameter(g.MAX_VERTEX_UNIFORM_VECTORS) <= 256; } catch { } window.RufflePlayer = { config: { publicPath: '/ruffle/', ...(few ? { preferredRenderer: 'webgl' } : {}) } }; const s = document.createElement('script'); s.src = '/ruffle/ruffle.js'; s.onload = yes; s.onerror = () => { flash = null; no(); }; document.head.append(s); });

/* Bureau */
const KNOWN = [['Download', 'download', 'Téléchargements'], ['DCIM', 'image', 'Photos'], ['Documents', 'file-text', 'Documents']];
function bar() {
  const t = topWin(), s = P.state; if (!$('task')) return;
  $('task').innerHTML = `<button class="t ${P.start ? 'on' : ''}" data-t="start" aria-label="Menu">${APPICON}</button>${P.wins.map(w => `<button class="t ${w === t ? 'on' : ''}" data-t="w:${w.id}">${I(w.file ? icon(w.file) : w.bin ? 'trash-2' : 'folder')}<span>${esc(w.file ? w.file.n : w.bin ? 'Corbeille' : title(here(w)))}</span></button>`).join('')}<div class="r">${s.wifi ? `<span>${esc(s.wifi)}</span>` : ''}${s.readOnly ? I('lock') + '<span>Lecture seule</span>' : ''}<span>${esc(s.name)}${s.battery >= 0 ? ` ${s.battery} %` : ''}</span><span>${new Date().toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit' })}</span></div>`;
}
function desk() {
  const s = P.state;
  $('desk').innerHTML = s.drives.slice(0, 1).map(d => `<button class="di" data-desk="${esc(d.id)}|" data-dir data-go="${esc(d.id)}|">${I('smartphone')}Téléphone</button>${KNOWN.map(([p, i, t]) => `<button class="di" data-desk="${esc(d.id)}|${p}" data-dir data-go="${esc(d.id)}|${p}">${I(i)}${t}</button>`).join('')}`).join('') + s.drives.slice(1).map(d => `<button class="di" data-desk="${esc(d.id)}|" data-dir data-go="${esc(d.id)}|">${I(DRIVEICON(d.id))}${esc(d.name)}</button>`).join('') + `<button class="di" data-desk="bin">${I('trash-2')}Corbeille</button>`;
}
function menu() {
  let m = pc.querySelector('.start'); if (!P.start) { if (m) m.remove(); return bar(); }
  if (!m) { m = document.createElement('div'); m.className = 'start'; pc.append(m); }
  m.innerHTML = `<div class="field" style="margin:0">${I('search')}<input id="sq" placeholder="Chercher un fichier, partout" aria-label="Chercher un fichier" autocomplete="off"></div><div id="sr"></div><div class="f"><button class="cb" data-t="clip">${I('clipboard-paste')}Presse-papiers</button>${P.state.safe ? `<button class="cb" data-t="cert">${I('shield-check')}Certificat du téléphone</button>` : ''}<button class="cb" data-t="walls">${I('image')}Changer le fond</button><button class="cb" data-t="out">${I('log-out')}Fermer la session</button></div>`;
  tiles(); $('sq').focus(); bar();
}
const tiles = () => { const p = P.state.drives[0]; $('sr').innerHTML = `<div class="tiles">${[[p.id + '|', 'smartphone', 'Téléphone'], ...KNOWN.map(([a, i, t]) => [p.id + '|' + a, i, t]), [p.id + '|Music', 'music', 'Musique'], ...P.state.drives.slice(1, 3).map(d => [d.id + '|', DRIVEICON(d.id), d.name]), ['bin', 'trash-2', 'Corbeille']].map(d => `<button class="tile" data-desk="${esc(d[0])}">${I(d[1])}${esc(d[2])}</button>`).join('')}</div>`; };
const spot = v => { const i = v.lastIndexOf('|'); return { d: v.slice(0, i), p: v.slice(i + 1) }; };
function openDesk(v) { P.start = false; menu(); v === 'bin' ? add({ bin: true, by: 'd', up: false, w: 600, h: 360 }) : add({ tabs: [spot(v)], t: 0 }); }

let DOOR = { word: false, remember: false, wall: 'lagon' };
let doorTimer;
async function login(text, code, lost) {
  // Un texte pas encore enregistré attend le retour de son auteur.
  if (lost) P.drafts = P.wins.filter(w => w.dirty && el(w)).map(w => ({ file: w.file, tabs: w.tabs, t: w.t, v: w.v, draft: el(w).querySelector('textarea').value }));
  clearInterval(doorTimer); P.in = false; P.wins = []; document.body.dataset.style = 'GLASS';
  try { DOOR = await api('/api/door'); } catch { /* the message below says enough */ }
  if (DOOR.blocked || DOOR.wait) return closed(DOOR);
  pc.innerHTML = `<div class="wall" id="wall"></div><form class="login" id="login"><div>${APPICON}<h3>Sindry Explorer</h3><p class="p">Tape le code à 6 chiffres affiché dans Explorer ou dans ton appli MFA${DOOR.word ? ', et ton mot de passe' : ''}.</p><input id="code" inputmode="numeric" maxlength="7" autocomplete="one-time-code" aria-label="Code à 6 chiffres" value="${esc(code || '')}">${DOOR.word ? '<input id="word" class="word" type="password" autocomplete="off" placeholder="Mot de passe" aria-label="Mot de passe">' : ''}${DOOR.remember ? '<label><input type="checkbox" id="keep">Se souvenir de ce PC pendant 30 jours</label>' : ''}<p class="p" id="cerr" role="alert" style="margin:10px 0 0">${esc(text || '')}</p><button class="btn main">Entrer</button></div></form>`;
  paper(DOOR.wall); $(code && DOOR.word ? 'word' : 'code').focus();
}
// Trop d'essais faux : la page dit quoi faire, et revient seule.
function closed(e) {
  clearInterval(doorTimer); const end = Date.now() + (e.wait || 0) * 1000;
  pc.innerHTML = `<div class="wall" id="wall"></div><div class="login"><div>${APPICON}<h3>${e.blocked ? 'Cet appareil est bloqué' : esc(e.message || 'Trop de codes faux')}</h3><p class="p">${e.blocked ? '10 codes faux à la suite. Pour le débloquer, ouvre Explorer sur le téléphone, puis Accès PC et Appareils.' : 'Réessaie dans <b id="left"></b>.'}</p>${e.blocked ? `<button class="btn main" id="back">Réessayer</button>` : ''}</div></div>`; paper(DOOR.wall);
  if (e.blocked) { $('back').onclick = () => login(); return; }
  const tick = () => { const s = Math.ceil((end - Date.now()) / 1000); if (s <= 0) return login(); $('left').textContent = `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`; }; doorTimer = setInterval(tick, 500); tick();
}
onClosed = text => { if (P.in) login(text, '', true); };
async function enter(code) {
  try { await api('/api/login', { code, word: $('word') ? $('word').value : '', keep: !!($('keep') && $('keep').checked) }); await start(); } catch (e) { if (e.wait || e.blocked) return closed(e); if (!$('cerr')) await login(); if (!$('cerr')) return; $('cerr').textContent = e.message; const c = $('code'); c.value = ''; c.focus(); }
}
// Le fond choisi sur le téléphone, ou ici.
const WALLS = [['lagon', 'Lagon'], ['braise', 'Braise'], ['dunes', 'Dunes']];
const wallUrl = (n, photo) => n === 'photo' ? '/wall?v=' + photo : `web/${n}.webp`;
function paper(n, photo) {
  const u = wallUrl(n, photo), e = $('wall'); if (!e || e.dataset.u === u) return; e.dataset.u = u;
  const w = new Image(); w.onload = () => { if ($('wall') === e && e.dataset.u === u) e.style.backgroundImage = `url(${u})`; }; w.src = u;
}
function walls() {
  const s = P.state, all = [...WALLS, ...(s.photo > 0 ? [['photo', 'Ma photo']] : [])];
  dialog(`<h3>Fond de la page</h3><p class="p">Pour mettre une de tes photos, passe par Accès PC sur le téléphone.</p><div class="walls">${all.map(([n, t]) => `<button data-a="${n}" aria-pressed="${s.wall === n}"><i style="background-image:url(${wallUrl(n, s.photo)})"></i>${t}</button>`).join('')}</div><div class="btns">${btn('close', 'Fermer')}</div>`,
    Object.fromEntries(all.map(([n]) => [n, async () => { try { await api('/api/wall', { name: n }); P.state.wall = n; paper(n, P.state.photo); } catch (e) { oops(e); } }])));
}
async function start() {
  P.state = await api('/api/state'); P.in = true; P.version = P.state.version; wear(P.state);
  pc.innerHTML = `<div class="wall" id="wall"></div><div class="desk" id="desk"></div><div id="wins"></div><div id="strips" style="position:absolute;right:14px;bottom:70px;display:grid;gap:8px;z-index:5003"></div><div class="task" id="task"></div><div class="toast" id="toast" role="status"></div>`;
  paper(P.state.wall, P.state.photo);
  desk(); bar(); add({ tabs: [{ d: P.state.drives[0].id, p: 'Download' }], t: 0 });
  const kept = P.drafts || []; P.drafts = null; kept.forEach(k => add({ ...k, w: 680, h: 440 })); if (kept.length) say('Ton texte non enregistré est revenu');
  heard();
}
// Un texte envoyé par le téléphone.
async function heard() { const n = P.state.clip; if (!n || n <= +(sessionStorage.clip || 0) || pc.querySelector('.dlg')) return; sessionStorage.clip = n; try { clips((await api('/api/clip')).text, true); } catch (e) { oops(e); } }
function clips(text = '', got) {
  dialog(`<h3>${got ? 'Texte reçu du téléphone' : 'Presse-papiers'}</h3><textarea class="ta" aria-label="Texte" placeholder="Écris ou colle un texte, un lien">${esc(text)}</textarea><p class="p" role="status"></p><div class="btns">${got ? btn('copy', 'Copier', 'main', 'copy') : btn('give', 'Envoyer au téléphone', 'main', 'send')}${btn('close', 'Fermer')}</div>`, {
    copy: async d => { const t = d.querySelector('textarea'); try { await navigator.clipboard.writeText(t.value); } catch { t.select(); document.execCommand('copy'); } say('Copié sur le PC'); },
    give: async d => { const v = d.querySelector('textarea').value; if (!v) return false; try { await api('/api/clip', { text: v }); say('Prêt à coller sur le téléphone'); } catch (e) { d.querySelector('.p').textContent = e.message; return false; } },
  }); const t = pc.querySelector('.ta'); if (got) t.select(); t.focus();
}
async function fingerprint(w, f) {
  try { const j = await follow(await api('/api/hash', { d: here(w).d, p: join(here(w).p, f.n) })); dialog(`<h3>Empreinte SHA-256</h3><p class="p">${esc(f.n)}</p><p class="hash">${esc(j.hash)}</p><p class="p">Sur le PC, PowerShell la calcule avec : Get-FileHash suivi du nom du fichier. Les deux doivent être identiques.</p><div class="btns">${btn('copy', 'Copier', 'main', 'copy')}${btn('close', 'Fermer')}</div>`, { copy: async () => { try { await navigator.clipboard.writeText(j.hash); say('Empreinte copiée'); } catch { say('Sélectionne-la à la main'); return false; } } }); } catch (e) { oops(e); }
}
setInterval(async () => {
  if (!P.in || document.hidden) return;
  try {
    const s = await api('/api/state'), old = P.state; P.state = s; wear(s); paper(s.wall, s.photo);
    if (JSON.stringify(s.drives) !== JSON.stringify(old.drives)) { P.kids = {}; desk(); }
    heard();
    // Pendant un envoi, chaque fichier reçu ferait tout relire.
    if (!P.sending && (s.version !== P.version || s.readOnly !== old.readOnly)) { P.version = s.version; P.kids = {}; reload(); }
    bar();
  } catch (e) { if (P.in) say(e.message); }
}, 3000);

/* Actions */
const from = w => ({ d: here(w).d, ps: chosen(w).map(f => join(here(w).p, f.n)) });
function clashAsk(list, go) {
  dialog(`<h3>${esc(list[0])}${list.length > 1 ? ` et ${list.length - 1} de plus` : ''} : déjà présent</h3><p class="p">Rien n'est remplacé sans ton accord. Deux dossiers du même nom sont réunis, sauf si tu gardes les deux.</p><div class="btns">${btn('both', 'Garder les deux', 'main')}${btn('skip', 'Passer')}${btn('over', 'Remplacer', 'del')}${btn('close', 'Annuler')}</div>`, { both: () => { go('BOTH'); }, skip: () => { go('SKIP'); }, over: () => { go('REPLACE'); } });
}
async function send(c, to, move, clash) {
  if (!canWrite(to.d) || (move && !canWrite(c.d))) return say(P.state.readOnly ? 'Lecture seule : change-le sur le téléphone' : 'Emplacement en lecture seule');
  if (move && c.d === to.d && c.ps.every(p => parent(p) === to.p)) return;
  try {
    const j = await api('/api/transfer', { fd: c.d, ps: c.ps, td: to.d, tp: to.p, move, clash });
    if (j.clashes) return clashAsk(j.clashes, k => send(c, to, move, k));
    const end = await follow(j); say(end.count ? (move ? 'Déplacé, copie vérifiée' : 'Copié') : 'Rien à faire');
  } catch (e) { oops(e); }
}
function trash(w) {
  const c = from(w), bin = drive(here(w).d).bin, n = c.ps.length; if (!n || !canWrite(c.d)) return;
  dialog(`<h3>Supprimer ${n > 1 ? count(n) : esc(last(c.ps[0]))} ?</h3><p class="p">${bin ? 'Récupérable dans la corbeille du téléphone.' : 'Il n\'y a pas de corbeille ici : ce sera définitif.'}</p><div class="btns">${btn('yes', bin ? 'Supprimer' : 'Supprimer pour toujours', 'del', 'trash-2')}${btn('close', 'Annuler')}</div>`, { yes: async () => {
    try { const j = await api('/api/delete', c); const e = await follow(j); say(bin ? 'Mis à la corbeille' : 'Supprimé', bin && e.ids && e.ids.length ? () => api('/api/bin/restore', { ids: e.ids }).then(reload).catch(oops) : null); } catch (e) { oops(e); }
  } });
}
function ask(head, v, go) { dialog(`<h3>${head}</h3><div class="field"><input value="${esc(v)}" aria-label="Nom" autocomplete="off"></div><p class="p" role="alert"></p><div class="btns">${btn('ok', 'Valider', 'main')}${btn('close', 'Annuler')}</div>`, { ok: async d => { try { const n = d.querySelector('input').value.trim(); if (n.includes('/')) throw new Error('Le nom ne peut pas contenir « / »'); await go(n); reload(); } catch (e) { d.querySelector('.p').textContent = e.message; return false; } } }); }
function get(u) { const a = document.createElement('a'); a.href = u; a.download = ''; document.body.append(a); a.click(); a.remove(); }

// Envoi depuis le PC : [chemin, fichier]
async function receive(to, files, clash) {
  if (!canWrite(to.d)) return say(P.state.readOnly ? 'Lecture seule : change-le sur le téléphone' : 'Emplacement en lecture seule');
  if (!files.length) return;
  try {
    if (!clash) {
      const there = new Set((await api('/api/list' + Q(to))).entries.map(e => e.n.toLowerCase())), tops = [...new Set(files.map(f => f[0].split('/')[0]))].filter(n => there.has(n.toLowerCase()));
      if (tops.length) return clashAsk(tops, k => receive(to, files, k));
    }
    const empty = new Set(files.filter(f => !f[1]).flatMap(([p]) => p.split('/').map((_, i, all) => all.slice(0, i + 1).join('/'))));
    for (const p of empty) { try { await api('/api/mkdir', { d: to.d, p: join(to.p, p) }); } catch (e) { if (e.status !== 409) throw e; } }
    const jobs = files.filter(f => f[1]).map(([p, f]) => ({ file: f, one: x => '/upload' + Q({ d: to.d, p: join(to.p, p), t: f.lastModified, clash, ...x }), many: '/api/up', body: { d: to.d, p: join(to.p, p), clash } }));
    if (!jobs.length) return reload();
    const box = { stop: false }, s = sending(jobs.length > 1 ? jobs.length + ' fichiers' : files.find(f => f[1])[0], () => { box.stop = true; box.xhrs && box.xhrs.forEach(x => x.abort()); });
    let S; try { S = await sendAll(jobs, box, s.set); } finally { s.end(); }
    P.version = 0; reload(); const more = S.bad.length > 1 ? ` (et ${S.bad.length - 1} de plus)` : '';
    say(S.bad.length ? `${S.bad[0][0].file.name} : ${S.bad[0][1].message}${more}` : box.stop ? 'Arrêté' : S.sent ? `${count(S.sent)} sur le téléphone, contenu vérifié` : 'Rien à envoyer');
  } catch (e) { oops(e); }
}
async function dropped(items) {
  // La liste se vide dès la première attente : tout est pris d'abord.
  const out = [], seen = []; for (const i of items) { if (i.kind !== 'file') continue; const e = i.webkitGetAsEntry && i.webkitGetAsEntry(), f = !e && i.getAsFile(); if (e) seen.push(e); else if (f) out.push([f.name, f]); }
  const visit = async (e, base) => {
    if (e.isFile) return out.push([base + e.name, await new Promise((y, n) => e.file(y, n))]);
    const r = e.createReader(); let any = false; for (;;) { const part = await new Promise((y, n) => r.readEntries(y, n)); if (!part.length) { if (!any) out.push([base + e.name, null]); break; } any = true; for (const c of part) await visit(c, base + e.name + '/'); }
  };
  for (const e of seen) await visit(e, ''); return out;
}
function visit(w, l) { w.hist.push(here(w)); w.tabs[w.t] = l; w.sel.clear(); w.q = ''; w.items = null; paint(w); load(w); bar(); }
function open_(w, f) {
  if (w.bin) return;
  if (f.d) return visit(w, { d: here(w).d, p: join(here(w).p, f.n) });
  const peers = kind(f) === 'image' ? shown(w).filter(x => kind(x) === 'image') : null;
  add({ file: f, peers, tabs: [here(w)], t: 0, w: Math.min(680, pc.clientWidth - 40), h: Math.min(480, pc.clientHeight - 90) });
}
let picking;
const again = w => { w.items = null; w.sel.clear(); w.q = ''; paint(w); load(w); bar(); };
const WACT = {
  min: w => { w.min = true; place(w); bar(); }, max: w => { w.max = !w.max; place(w); }, close: shut,
  tab: (w, v) => { w.t = +v; again(w); }, untab: (w, v) => { if (w.tabs.length === 1) return shut(w); w.tabs.splice(+v, 1); w.t = Math.min(w.t - (+v < w.t ? 1 : 0), w.tabs.length - 1); again(w); }, newtab: w => { w.tabs.push({ ...here(w) }); w.t = w.tabs.length - 1; again(w); },
  back: w => { w.tabs[w.t] = w.hist.pop(); again(w); }, up: w => visit(w, { d: here(w).d, p: parent(here(w).p) }), crumb: (w, v) => visit(w, { d: here(w).d, p: here(w).p.split('/').slice(0, +v).join('/') }),
  sort: (w, k) => { w.up = w.by === k ? !w.up : k === 'n' || k === 't'; w.by = k; paint(w); }, view: w => { w.view = w.view === 'grid' ? 'cols' : 'grid'; paint(w); },
  copy: w => { P.clip = { ...from(w), move: false }; P.wins.forEach(x => !x.file && paint(x)); say(`${count(P.clip.ps.length)} à coller`); }, cut: w => { P.clip = { ...from(w), move: true }; P.wins.forEach(x => !x.file && paint(x)); },
  paste: w => { const c = P.clip; if (!c) return; if (c.move) P.clip = null; send(c, here(w), c.move); }, delete: trash,
  new: w => ask('Nouveau dossier', 'Nouveau dossier', n => api('/api/mkdir', { d: here(w).d, p: join(here(w).p, n) })),
  rename: w => { const f = chosen(w)[0]; if (f) ask('Renommer', f.n, n => api('/api/rename', { d: here(w).d, p: join(here(w).p, f.n), name: n })); },
  upload: w => { picking = here(w); $('pick').click(); },
  dl: w => { const l = here(w), n = w.file ? [w.file] : chosen(w); if (n.length === 1 && !n[0].d) get(url(w, n[0], { dl: 1 })); else if (n.length) api('/api/zip', { d: l.d, ps: n.map(f => join(l.p, f.n)) }).then(z => get('/zip' + Q({ id: z.id }))).catch(oops); },
  turn: (w, v) => { const i = w.peers.findIndex(f => f.n === w.file.n); w.file = w.peers[(i + +v + w.peers.length) % w.peers.length]; paintFile(w); bar(); },
  hash: w => { const f = chosen(w)[0]; if (f && !f.d) fingerprint(w, f); },
  save: async (w, how) => {
    const t = el(w).querySelector('textarea'); if (!t) return; const v = t.value, l = here(w), p = join(l.p, w.file.n);
    try {
      const r = await put('/text' + Q({ d: l.d, p, v: how ? undefined : w.v, copy: how === 'copy' ? 1 : undefined }), v);
      w.v = r.v; if (r.name !== w.file.n) { w.file = { ...w.file, n: r.name }; el(w).querySelector('.wt span').textContent = r.name; bar(); }
      w.dirty = t.value !== v; say(how === 'copy' ? `Enregistré dans ${r.name}` : 'Enregistré sur le téléphone');
    } catch (e) {
      if (e.status !== 412) return oops(e);
      dialog(`<h3>${esc(w.file.n)} a changé sur le téléphone</h3><p class="p">Il a été modifié après que tu l'as ouvert ici.</p><div class="btns">${btn('copy', 'Enregistrer une copie', 'main')}${btn('over', 'Remplacer', 'del')}${btn('see', 'Voir la version du téléphone')}${btn('close', 'Annuler')}</div>`, { copy: () => { WACT.save(w, 'copy'); }, over: () => { WACT.save(w, 'over'); }, see: () => { add({ file: w.file, tabs: [l], t: 0, w: 560, h: 420 }); } });
    }
  },
  restore: w => api('/api/bin/restore', { ids: [...w.sel] }).then(() => { reload(); say('Remis à sa place'); }).catch(oops),
  kill: w => wipe([...w.sel]), empty: w => wipe(w.items.map(f => f.id)),
};
const wipe = ids => ids.length && dialog(`<h3>Effacer ${count(ids.length)} pour toujours ?</h3><p class="p">Cette fois, rien ne sera récupérable.</p><div class="btns">${btn('yes', 'Effacer', 'del')}${btn('close', 'Annuler')}</div>`, { yes: () => api('/api/bin/erase', { ids }).then(follow).then(() => say('Effacé')).catch(oops) });

/* Souris et clavier */
const fileAt = t => { const r = t.closest && t.closest('[data-f]'); if (!r) return null; const w = W(r.closest('[data-win]').dataset.win), f = (w.items || []).find(x => key(w, x) === r.dataset.f); return f && { r, w, f }; };
// Redessiner tout ferait perdre le double-clic et le glisser : seules les marques changent.
function marks(w) { el(w).querySelectorAll('[data-f]').forEach(r => r.classList.toggle('sel', w.sel.has(r.dataset.f))); const k = w.sel.size, ok = !w.bin && canWrite(here(w).d); [['dl', k], ['copy', k], ['cut', k && ok], ['delete', k && ok], ['restore', k && !P.state.readOnly], ['kill', k && !P.state.readOnly]].forEach(([a, on]) => { const b = el(w).querySelector(`.cmd [data-w="${a}"]`); if (b) b.disabled = !on; }); el(w).querySelector('.ws').firstChild.nextElementSibling?.remove(); if (k) el(w).querySelector('.ws').firstChild.insertAdjacentHTML('afterend', `<span>${count(k)}, ${size(chosen(w).reduce((a, f) => a + Math.max(0, f.s), 0))}</span>`); }
function pick(w, f, e) {
  const k = key(w, f);
  if (e.shiftKey && w.last) { const l = shown(w).map(x => key(w, x)), a = l.indexOf(w.last), b = l.indexOf(k); if (!e.ctrlKey) w.sel.clear(); l.slice(Math.min(a, b), Math.max(a, b) + 1).forEach(x => w.sel.add(x)); }
  else { if (e.ctrlKey || e.metaKey) w.sel.has(k) ? w.sel.delete(k) : w.sel.add(k); else { w.sel.clear(); w.sel.add(k); } w.last = k; }
  marks(w);
}
pc.addEventListener('submit', e => { e.preventDefault(); enter($('code').value); });
pc.addEventListener('click', e => {
  if (!P.in || e.target.closest('.dlg,.toast,.xf')) return;
  const ctx = pc.querySelector('.ctx'); if (ctx && !ctx.contains(e.target)) ctx.remove();
  const t = e.target.closest('[data-t]'), d = e.target.closest('[data-desk]'), hit = e.target.closest('[data-hit]');
  if (t) { const v = t.dataset.t; if (v === 'walls') { P.start = false; menu(); walls(); } else if (v === 'clip') { P.start = false; menu(); clips(); } else if (v === 'cert') { P.start = false; menu(); get('/certificat'); } else if (v === 'start') { P.start = !P.start; menu(); } else if (v === 'out') api('/api/logout', {}).finally(() => login('Session fermée.')); else { const w = W(v.slice(2)); if (w === topWin()) w.min = true; else { w.min = false; w.z = ++P.z; } place(w); bar(); } return; }
  // One click opens; the second of a double click, a habit from Windows, must not open it again.
  if (d) return e.detail > 1 ? undefined : openDesk(d.dataset.desk);
  if (hit) { const l = spot(hit.dataset.hit), n = last(l.p); P.start = false; menu(); add({ tabs: [{ d: l.d, p: parent(l.p) }], t: 0, sel: new Set([n]), show: n }); return; }
  if (P.start && !e.target.closest('.start')) { P.start = false; menu(); }
  const s = e.target.closest('[data-win]'); if (!s) return; const w = W(s.dataset.win); if (!w) return;
  const b = e.target.closest('[data-w]'); if (b) { const i = b.dataset.w.indexOf(':'); return WACT[i < 0 ? b.dataset.w : b.dataset.w.slice(0, i)](w, b.dataset.w.slice(i + 1)); }
  const g = e.target.closest('[data-go]'); if (g) return visit(w, spot(g.dataset.go));
  const o = fileAt(e.target); if (o) pick(w, o.f, e); else if (e.target.closest('[data-list]') && w.sel.size) { w.sel.clear(); marks(w); }
});
pc.addEventListener('dblclick', e => { const o = P.in && fileAt(e.target); if (o) return open_(o.w, o.f); const h = e.target.closest('[data-drag]'); if (h && !e.target.closest('button')) WACT.max(W(h.closest('[data-win]').dataset.win)); });
let findTimer;
pc.addEventListener('input', e => {
  if (e.target.dataset.q) { const w = W(e.target.dataset.q); w.q = e.target.value; paint(w); }
  if (e.target.id === 'sq') { clearTimeout(findTimer); const q = e.target.value.trim(); if (!q) return tiles(); findTimer = setTimeout(() => {
    const now = () => $('sr') && $('sq').value.trim() === q; let left = P.state.drives.length, any = false; $('sr').innerHTML = '<div class="empty" id="sw">Recherche</div>';
    // Chaque emplacement répond à son rythme : le téléphone n'attend pas le NAS.
    P.state.drives.forEach(async d => {
      let hits = []; try { hits = (await api('/api/find' + Q({ d: d.id, p: '', q }))).hits; } catch { /* un emplacement débranché ne cache pas les autres */ }
      if (!now()) return; left--; any = any || hits.length > 0;
      $('sw').insertAdjacentHTML('beforebegin', hits.map(h => `<button class="row" data-hit="${esc(d.id + '|' + h.p)}"><span class="fi">${I(icon(h))}</span><span>${esc(h.n)}<small>${esc(d.name + (parent(h.p) ? ', ' + parent(h.p) : ''))}</small></span></button>`).join(''));
      if (left) return; if (any) $('sw').remove(); else $('sw').textContent = 'Aucun fichier à ce nom.';
    });
  }, 350); }
});
pc.addEventListener('contextmenu', e => {
  const s = e.target.closest('[data-win]'); if (!s || !P.in) return; const w = W(s.dataset.win); if (w.file || !e.target.closest('[data-list]')) return; e.preventDefault();
  pc.querySelectorAll('.ctx').forEach(x => x.remove());
  const o = fileAt(e.target); if (o && !w.sel.has(key(w, o.f))) { w.sel.clear(); w.sel.add(key(w, o.f)); } if (!o) w.sel.clear(); marks(w); front(w);
  const ok = !w.bin && canWrite(here(w).d), rw = !P.state.readOnly, m = document.createElement('div'), r = pc.getBoundingClientRect(); m.className = 'ctx';
  const L = w.bin ? [['restore', 'undo-2', 'Remettre à sa place', o && rw], ['kill', 'x', 'Effacer pour toujours', o && rw]] : o ? [['open', 'folder-open', 'Ouvrir', 1], ['dl', 'download', 'Télécharger sur le PC', 1], 0, ['copy', 'copy', 'Copier', 1], ['cut', 'scissors', 'Couper', ok], ['rename', 'pencil', 'Renommer', ok && w.sel.size === 1], ['hash', 'shield-check', 'Empreinte SHA-256', w.sel.size === 1 && !o.f.d], 0, ['delete', 'trash-2', 'Supprimer', ok]] : [['new', 'folder-plus', 'Nouveau dossier', ok], ['paste', 'clipboard-paste', 'Coller', ok && P.clip], ['upload', 'upload', 'Envoyer un fichier ici', ok], 0, ['view', 'layout-grid', 'Changer d\'affichage', 1]];
  m.innerHTML = L.map(x => x ? `<button data-m="${x[0]}" ${x[3] ? '' : 'disabled'}>${I(x[1])}${x[2]}</button>` : '<hr>').join(''); pc.append(m);
  m.style.left = Math.min(e.clientX - r.left, r.width - m.offsetWidth - 8) + 'px'; m.style.top = Math.max(0, Math.min(e.clientY - r.top, r.height - m.offsetHeight - 64)) + 'px';
  m.onclick = v => { const b = v.target.closest('[data-m]'); if (!b) return; v.stopPropagation(); m.remove(); b.dataset.m === 'open' ? open_(w, o.f) : WACT[b.dataset.m](w); };
});
pc.addEventListener('pointerdown', e => {
  const s = e.target.closest('[data-win]'); if (!s) return; const w = W(s.dataset.win); if (!w) return; front(w);
  const grip = e.target.closest('[data-size]'); if (!grip && (!e.target.closest('[data-drag]') || e.target.closest('button')) || w.max) return;
  const x = e.clientX - (grip ? w.w : w.x), y = e.clientY - (grip ? w.h : w.y);
  // Une vidéo ou un PDF avalerait la souris.
  $('wins').style.pointerEvents = 'none';
  const mv = m => { if (grip) { w.w = Math.max(320, m.clientX - x); w.h = Math.max(220, m.clientY - y); } else { w.x = Math.max(120 - w.w, Math.min(pc.clientWidth - 120, m.clientX - x)); w.y = Math.max(0, Math.min(pc.clientHeight - 100, m.clientY - y)); } place(w); };
  const up = () => { $('wins').style.pointerEvents = ''; ['pointerup', 'pointercancel'].forEach(t => removeEventListener(t, up)); removeEventListener('pointermove', mv); };
  addEventListener('pointermove', mv); addEventListener('pointerup', up); addEventListener('pointercancel', up);
});
let dragged = null;
const target = t => { if (!t.closest) return null; const o = fileAt(t); if (o && o.f.d && !o.w.bin) return [o.r, { d: here(o.w).d, p: join(here(o.w).p, o.f.n) }]; const d = t.closest('[data-dir]'); if (d) return [d, spot(d.dataset.go)]; const l = t.closest('[data-list]'); if (l) { const w = W(l.closest('[data-win]').dataset.win); if (!w.bin) return [l, here(w)]; } return null; };
const clean = () => pc.querySelectorAll('.drop').forEach(x => x.classList.remove('drop'));
pc.addEventListener('dragstart', e => { const o = fileAt(e.target); if (!o) return; if (!o.w.sel.has(o.f.n)) { o.w.sel.clear(); o.w.sel.add(o.f.n); marks(o.w); } dragged = from(o.w); e.dataTransfer.setData('text/plain', o.f.n); e.dataTransfer.effectAllowed = 'copyMove'; });
addEventListener('dragover', e => { e.preventDefault(); if (!P.in) return; const g = target(e.target); clean(); if (g) g[0].classList.add('drop'); });
addEventListener('drop', async e => {
  e.preventDefault(); clean(); if (!P.in) return; const g = target(e.target), d = dragged; dragged = null; if (!g) return;
  if (d) { if (!d.ps.includes(g[1].p) || d.d !== g[1].d) send(d, g[1], !e.ctrlKey && d.d === g[1].d); return; }
  try { receive(g[1], await dropped(e.dataTransfer.items)); } catch (x) { oops(x); }
});
pc.addEventListener('dragend', () => { dragged = null; clean(); });
$('pick').onchange = e => { const f = [...e.target.files]; e.target.value = ''; receive(picking, f.map(x => [x.name, x])); };
addEventListener('keydown', e => {
  if (!P.in || pc.querySelector('.dlg')) return; const w = topWin();
  if (e.key === 'Escape') { pc.querySelectorAll('.ctx').forEach(x => x.remove()); if (P.start) { P.start = false; menu(); } }
  if (w && w.file && (e.ctrlKey || e.metaKey) && e.key === 's') { e.preventDefault(); if (kind(w.file) === 'text') WACT.save(w); }
  if (w && w.peers && w.peers.length > 1 && (e.key === 'ArrowLeft' || e.key === 'ArrowRight') && !e.target.matches('input,textarea')) return WACT.turn(w, e.key === 'ArrowLeft' ? -1 : 1);
  if (e.target.matches('input,textarea') || !w || w.file) return;
  const c = e.ctrlKey || e.metaKey, o = fileAt(e.target), one = chosen(w);
  if (e.key === 'Enter' && (o || one.length === 1)) open_(w, o ? o.f : one[0]);
  if (c && e.key === 'a') { e.preventDefault(); shown(w).forEach(f => w.sel.add(key(w, f))); marks(w); }
  if (w.bin) return; const ok = canWrite(here(w).d);
  if (e.key === 'Delete') trash(w); if (e.key === 'F2' && ok) { e.preventDefault(); WACT.rename(w); } if (e.key === 'Backspace' && here(w).p) WACT.up(w);
  if (c && e.key === 'c' && one.length) WACT.copy(w); if (c && e.key === 'x' && one.length && ok) WACT.cut(w);
});
// Ctrl+V : une capture d'écran ou des fichiers du PC, sinon ce qui a été copié ici.
addEventListener('paste', e => {
  if (!P.in || pc.querySelector('.dlg') || e.target.matches && e.target.matches('input,textarea')) return; const w = topWin(); if (!w || w.file || w.bin || !canWrite(here(w).d)) return;
  const f = [...(e.clipboardData ? e.clipboardData.files : [])], z = n => String(n).padStart(2, '0'), t = new Date();
  if (f.length) receive(here(w), f.map((x, i) => [x.name === 'image.png' ? `Capture ${t.getFullYear()}-${z(t.getMonth() + 1)}-${z(t.getDate())} ${z(t.getHours())}h${z(t.getMinutes())}m${z(t.getSeconds())}${i ? ' ' + (i + 1) : ''}.png` : x.name, x])); else if (P.clip) WACT.paste(w);
});
pc.addEventListener('error', e => { const i = e.target; if (i.tagName === 'IMG' && i.dataset.i && i.parentNode) i.parentNode.innerHTML = I(i.dataset.i); }, true);
addEventListener('beforeunload', e => { if (P.busy || P.wins.some(w => w.dirty)) e.preventDefault(); });

// Le QR code du téléphone porte le code après le « # » : il n'est jamais envoyé dans une adresse.
(async () => {
  const code = location.hash.slice(1); if (code) history.replaceState(null, '', '/');
  try { await start(); return; } catch (e) { if (!code) return login(e.status === 401 ? '' : e.message); }
  // Avec un mot de passe, le code du QR code ne suffit pas.
  await login('', code); if (!DOOR.word) enter(code);
})();
