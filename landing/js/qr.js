/* Minimal QR encoder (byte mode, error-correction M, versions 1–10). Returns a boolean matrix. */
window.FORJA_QR = (function () {
  'use strict';
  var EXP = new Array(512), LOG = new Array(256);
  (function () { var x = 1; for (var i = 0; i < 255; i++) { EXP[i] = x; LOG[x] = i; x <<= 1; if (x & 0x100) x ^= 0x11d; } for (var j = 255; j < 512; j++) EXP[j] = EXP[j - 255]; })();
  function mul(a, b) { return (a && b) ? EXP[LOG[a] + LOG[b]] : 0; }
  function rs(data, ec) {
    var gen = [1], i, j;
    for (i = 0; i < ec; i++) { var ng = new Array(gen.length + 1); for (j = 0; j < ng.length; j++) ng[j] = 0; for (j = 0; j < gen.length; j++) { ng[j] ^= gen[j]; ng[j + 1] ^= mul(gen[j], EXP[i]); } gen = ng; }
    var res = data.slice(); for (i = 0; i < ec; i++) res.push(0);
    for (i = 0; i < data.length; i++) { var c = res[i]; if (c) for (j = 0; j < gen.length; j++) res[i + j] ^= mul(gen[j], c); }
    return res.slice(data.length);
  }
  var RS_M = { 1: [[1, 26, 16]], 2: [[1, 44, 28]], 3: [[1, 70, 44]], 4: [[2, 50, 32]], 5: [[2, 67, 43]], 6: [[4, 43, 27]], 7: [[4, 49, 31]], 8: [[2, 60, 38], [2, 61, 39]], 9: [[3, 58, 36], [2, 59, 37]], 10: [[4, 69, 43], [1, 70, 44]] };
  var ALIGN = { 1: [], 2: [6, 18], 3: [6, 22], 4: [6, 26], 5: [6, 30], 6: [6, 34], 7: [6, 22, 38], 8: [6, 24, 42], 9: [6, 26, 46], 10: [6, 28, 50] };
  var G15 = 0x537, G15M = 0x5412, G18 = 0x1F25;
  function digit(d) { var n = 0; while (d) { n++; d >>>= 1; } return n; }
  function bchFormat(data) { var d = data << 10; while (digit(d) - digit(G15) >= 0) d ^= G15 << (digit(d) - digit(G15)); return ((data << 10) | d) ^ G15M; }
  function bchVersion(v) { var d = v << 12; while (digit(d) - digit(G18) >= 0) d ^= G18 << (digit(d) - digit(G18)); return (v << 12) | d; }
  function mask(p, i, j) {
    switch (p) {
      case 0: return (i + j) % 2 === 0; case 1: return i % 2 === 0; case 2: return j % 3 === 0; case 3: return (i + j) % 3 === 0;
      case 4: return (Math.floor(i / 2) + Math.floor(j / 3)) % 2 === 0; case 5: return (i * j) % 2 + (i * j) % 3 === 0;
      case 6: return ((i * j) % 2 + (i * j) % 3) % 2 === 0; default: return ((i * j) % 3 + (i + j) % 2) % 2 === 0;
    }
  }
  function utf8(s) { var out = [], e = unescape(encodeURIComponent(s)); for (var i = 0; i < e.length; i++) out.push(e.charCodeAt(i)); return out; }
  function pickVersion(len) {
    for (var v = 1; v <= 10; v++) { var tot = 0, bl = RS_M[v]; for (var k = 0; k < bl.length; k++) tot += bl[k][0] * bl[k][2]; var need = 4 + (v < 10 ? 8 : 16) + 8 * len; if (need <= tot * 8) return v; }
    return 0;
  }
  function codewords(bytes, v) {
    var bits = [], k;
    function put(val, n) { for (var i = n - 1; i >= 0; i--) bits.push((val >>> i) & 1); }
    put(4, 4); put(bytes.length, v < 10 ? 8 : 16); for (k = 0; k < bytes.length; k++) put(bytes[k], 8);
    var bl = RS_M[v], total = 0; for (k = 0; k < bl.length; k++) total += bl[k][0] * bl[k][2];
    for (k = 0; k < 4 && bits.length < total * 8; k++) bits.push(0);
    while (bits.length % 8) bits.push(0);
    var data = []; for (k = 0; k < bits.length; k += 8) { var b = 0; for (var q = 0; q < 8; q++) b = (b << 1) | bits[k + q]; data.push(b); }
    for (k = 0; data.length < total; k++) data.push(k % 2 ? 0x11 : 0xEC);
    var dc = [], ecb = [], off = 0, maxDc = 0, maxEc = 0;
    for (k = 0; k < bl.length; k++) for (var r = 0; r < bl[k][0]; r++) {
      var dcLen = bl[k][2], ecLen = bl[k][1] - bl[k][2];
      var d = data.slice(off, off + dcLen); off += dcLen; dc.push(d); ecb.push(rs(d, ecLen));
      maxDc = Math.max(maxDc, dcLen); maxEc = Math.max(maxEc, ecLen);
    }
    var out = [], i;
    for (i = 0; i < maxDc; i++) for (k = 0; k < dc.length; k++) if (i < dc[k].length) out.push(dc[k][i]);
    for (i = 0; i < maxEc; i++) for (k = 0; k < ecb.length; k++) if (i < ecb[k].length) out.push(ecb[k][i]);
    return out;
  }
  function build(v, data, mp) {
    var n = 17 + 4 * v, m = [], r, c, i;
    for (r = 0; r < n; r++) { m.push(new Array(n)); for (c = 0; c < n; c++) m[r][c] = null; }
    function finder(row, col) { for (r = -1; r <= 7; r++) { if (row + r < 0 || n <= row + r) continue; for (c = -1; c <= 7; c++) { if (col + c < 0 || n <= col + c) continue; m[row + r][col + c] = (r >= 0 && r <= 6 && (c === 0 || c === 6)) || (c >= 0 && c <= 6 && (r === 0 || r === 6)) || (r >= 2 && r <= 4 && c >= 2 && c <= 4); } } }
    finder(0, 0); finder(n - 7, 0); finder(0, n - 7);
    var pos = ALIGN[v];
    for (i = 0; i < pos.length; i++) for (var j = 0; j < pos.length; j++) {
      var row = pos[i], col = pos[j]; if (m[row][col] !== null) continue;
      for (r = -2; r <= 2; r++) for (c = -2; c <= 2; c++) m[row + r][col + c] = (r === -2 || r === 2 || c === -2 || c === 2 || (r === 0 && c === 0));
    }
    for (r = 8; r < n - 8; r++) if (m[r][6] === null) m[r][6] = r % 2 === 0;
    for (c = 8; c < n - 8; c++) if (m[6][c] === null) m[6][c] = c % 2 === 0;
    if (v >= 7) { var vb = bchVersion(v); for (i = 0; i < 18; i++) { var md = ((vb >> i) & 1) === 1; m[Math.floor(i / 3)][i % 3 + n - 8 - 3] = md; m[i % 3 + n - 8 - 3][Math.floor(i / 3)] = md; } }
    var fb = bchFormat((0 << 3) | mp);   // EC level M = 0
    for (i = 0; i < 15; i++) { var f = ((fb >> i) & 1) === 1; if (i < 6) m[i][8] = f; else if (i < 8) m[i + 1][8] = f; else m[n - 15 + i][8] = f; }
    for (i = 0; i < 15; i++) { var g = ((fb >> i) & 1) === 1; if (i < 8) m[8][n - i - 1] = g; else if (i < 9) m[8][15 - i - 1 + 1] = g; else m[8][15 - i - 1] = g; }
    m[n - 8][8] = true;
    var inc = -1, row2 = n - 1, bi = 7, by = 0;
    for (var col2 = n - 1; col2 > 0; col2 -= 2) {
      if (col2 === 6) col2--;
      for (;;) {
        for (c = 0; c < 2; c++) {
          if (m[row2][col2 - c] === null) {
            var dark = false; if (by < data.length) dark = ((data[by] >>> bi) & 1) === 1;
            if (mask(mp, row2, col2 - c)) dark = !dark;
            m[row2][col2 - c] = dark; bi--; if (bi === -1) { by++; bi = 7; }
          }
        }
        row2 += inc; if (row2 < 0 || n <= row2) { row2 -= inc; inc = -inc; break; }
      }
    }
    return m;
  }
  function penalty(m) {   // ISO 18004 mask evaluation (N1=3, N2=3, N3=40, N4=10)
    var n = m.length, lost = 0, r, c, k, run, prev;
    function line(get) {   // rules 1 and 3 along one line
      run = 0; prev = null; var s = '';
      for (k = 0; k < n; k++) { var d = get(k); s += d ? '1' : '0'; if (d === prev) run++; else { if (run >= 5) lost += run - 2; run = 1; prev = d; } }
      if (run >= 5) lost += run - 2;
      var idx = -1; while ((idx = s.indexOf('10111010000', idx + 1)) !== -1) lost += 40;
      idx = -1; while ((idx = s.indexOf('00001011101', idx + 1)) !== -1) lost += 40;
    }
    for (r = 0; r < n; r++) line(function (i) { return m[r][i]; });
    for (c = 0; c < n; c++) line(function (i) { return m[i][c]; });
    for (r = 0; r < n - 1; r++) for (c = 0; c < n - 1; c++) if (m[r][c] === m[r + 1][c] && m[r][c] === m[r][c + 1] && m[r][c] === m[r + 1][c + 1]) lost += 3;
    var dark = 0; for (r = 0; r < n; r++) for (c = 0; c < n; c++) if (m[r][c]) dark++;
    lost += 10 * Math.floor(Math.abs(100 * dark / (n * n) - 50) / 5);
    return lost;
  }
  function encode(text, forcedMask) {
    var bytes = utf8(text), v = pickVersion(bytes.length); if (!v) return null;
    var data = codewords(bytes, v), best = null, bestP = Infinity;
    if (typeof forcedMask === 'number') return build(v, data, forcedMask);
    for (var p = 0; p < 8; p++) { var m = build(v, data, p), pen = penalty(m); if (pen < bestP) { bestP = pen; best = m; } }
    return best;
  }
  function svg(text, dark, light) {
    var m = encode(text); if (!m) return '';
    var n = m.length, q = 2, s = n + q * 2, d = '';
    for (var r = 0; r < n; r++) for (var c = 0; c < n; c++) if (m[r][c]) d += 'M' + (c + q) + ' ' + (r + q) + 'h1v1h-1z';
    return '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ' + s + ' ' + s + '" shape-rendering="crispEdges" role="img"><rect width="' + s + '" height="' + s + '" fill="' + (light || '#fff') + '"/><path d="' + d + '" fill="' + (dark || '#000') + '"/></svg>';
  }
  return { encode: encode, svg: svg };
})();
