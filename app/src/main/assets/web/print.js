// L'empreinte SHA-256 d'un morceau (FIPS 180-4), pour les navigateurs sans HTTPS.
const SHA = (() => { const k = [], h = []; for (let n = 2; k.length < 64; n++) { let first = true; for (let i = 2; i * i <= n; i++) if (n % i === 0) { first = false; break; } if (first) { if (h.length < 8) h.push((Math.sqrt(n) % 1) * 4294967296 | 0); k.push((Math.cbrt(n) % 1) * 4294967296 | 0); } } return { k: new Int32Array(k), h }; })();
function print(m) {
  const n = m.length, all = new Uint8Array(((n + 72) >> 6) << 6), H = Int32Array.from(SHA.h), W = new Int32Array(64), K = SHA.k, v = new DataView(all.buffer);
  all.set(m); all[n] = 128; v.setUint32(all.length - 8, Math.floor(n / 536870912)); v.setUint32(all.length - 4, n << 3);
  for (let p = 0; p < all.length; p += 64) {
    for (let i = 0; i < 16; i++) W[i] = v.getInt32(p + i * 4);
    for (let i = 16; i < 64; i++) { const a = W[i - 15], b = W[i - 2]; W[i] = W[i - 16] + W[i - 7] + ((a >>> 7 | a << 25) ^ (a >>> 18 | a << 14) ^ a >>> 3) + ((b >>> 17 | b << 15) ^ (b >>> 19 | b << 13) ^ b >>> 10) | 0; }
    let a = H[0], b = H[1], c = H[2], d = H[3], e = H[4], f = H[5], g = H[6], h = H[7];
    for (let i = 0; i < 64; i++) { const x = h + ((e >>> 6 | e << 26) ^ (e >>> 11 | e << 21) ^ (e >>> 25 | e << 7)) + (e & f ^ ~e & g) + K[i] + W[i] | 0, y = ((a >>> 2 | a << 30) ^ (a >>> 13 | a << 19) ^ (a >>> 22 | a << 10)) + (a & b ^ a & c ^ b & c) | 0; h = g; g = f; f = e; e = d + x | 0; d = c; c = b; b = a; a = x + y | 0; }
    H[0] += a; H[1] += b; H[2] += c; H[3] += d; H[4] += e; H[5] += f; H[6] += g; H[7] += h;
  }
  return Array.from(H, x => (x >>> 0).toString(16).padStart(8, '0')).join('');
}
onmessage = e => e.ports[0].postMessage(print(new Uint8Array(e.data)));
