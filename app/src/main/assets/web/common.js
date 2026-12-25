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
  if (!r.ok) throw Object.assign(new Error(data.error || 'Erreur ' + r.status), { status: r.status });
  return data;
}
// L'envoi d'un fichier, avec sa progression ; fetch ne sait pas la donner.
function put(url, body, onProgress, box = {}) {
  return new Promise((yes, no) => {
    const x = box.xhr = new XMLHttpRequest();
    x.open('PUT', url); x.setRequestHeader('X-Explorer', '1');
    x.upload.onprogress = e => onProgress && onProgress(e.loaded);
    x.onload = () => { let d = {}; try { d = JSON.parse(x.responseText); } catch { } x.status < 300 ? yes(d) : no(Object.assign(new Error(d.error || 'Erreur ' + x.status), { status: x.status })); };
    x.onerror = () => no(new Error('Le téléphone ne répond plus')); x.onabort = () => no(new Error('Arrêté'));
    x.send(body);
  });
}
function wear(s) {
  document.body.dataset.style = s.style;
  Object.entries(s.vars || {}).forEach(([k, v]) => document.documentElement.style.setProperty('--' + k, v));
}
