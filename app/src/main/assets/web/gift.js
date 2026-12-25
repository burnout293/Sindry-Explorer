// La page d'un autre téléphone : recevoir ce qui est offert, ou envoyer.
const box = $('gift');
let G = null, note = '', part = -1;
const row = (f, i) => `<a class="row" href="/gift/file${Q({ i })}" download><span class="fi">${kind(f) === 'image' || kind(f) === 'video' ? `<img alt="" src="/gift/thumb${Q({ i })}" data-i="${icon(f)}">` : I(icon(f))}</span><span>${esc(f.n)}<small>${f.d ? 'Dossier, reçu en zip' : size(f.s)}</small></span>${I('download')}</a>`;
function draw() {
  box.innerHTML = `${APPICON}<h1>${esc(G.name)}</h1><p class="p">${G.gifts.length ? 'Touche un fichier pour le recevoir.' : 'Tu peux envoyer des fichiers à ce téléphone.'}</p>${G.gifts.map(row).join('')}
    ${G.gifts.length > 1 ? `<a class="btn main" href="/gift/all" download>${I('download')}Tout recevoir en zip</a>` : ''}<button class="btn ${G.gifts.length ? '' : 'main'}" id="give">${I('upload')}Envoyer des fichiers à ce téléphone</button>${part >= 0 ? `<div class="meter"><i style="width:${Math.round(part * 100)}%"></i></div>` : ''}<p class="p" role="status" style="margin-top:12px">${esc(note)}</p>`;
  box.querySelectorAll('.fi img').forEach(i => { i.onerror = () => { i.parentNode.innerHTML = I(i.dataset.i); }; });
  $('give').onclick = () => $('pick').click();
}
$('pick').onchange = async e => {
  const files = [...e.target.files]; e.target.value = ''; const sum = files.reduce((a, f) => a + f.size, 0) || 1; let done = 0;
  try { for (const f of files) { await put('/gift/give' + Q({ n: f.name, t: f.lastModified }), f, n => { part = (done + n) / sum; note = `Envoi de ${f.name}`; draw(); }); done += f.size; } note = `${count(files.length)} sur ${G.name}, dans Download/Reçus`; } catch (x) { note = x.message; }
  part = -1; draw();
};
onClosed = text => { box.innerHTML = `${APPICON}<h1>Partage terminé</h1><p class="p">${esc(text || '')} Demande un nouveau code sur l'autre téléphone.</p>`; };
(async () => {
  const token = location.hash.slice(1); if (token) history.replaceState(null, '', '/gift');
  try { if (token) await api('/api/login', { token }); G = await api('/api/gift'); wear(G); draw(); } catch (e) { onClosed(e.message + '.'); }
})();
