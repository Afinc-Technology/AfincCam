// Testa a logica das paginas que da para rodar fora do navegador: a traducao do painel e a reducao de imagem
// do decodificador da camera do Windows. As funcoes sao tiradas dos proprios arquivos, entao o teste roda o
// codigo que vai para o usuario.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';

const root = new URL('../../', import.meta.url);
const read = p => fs.readFileSync(new URL(p, root), 'utf8');

// tira do texto a declaracao que comeca em `start` e vai ate o fecho do primeiro bloco aberto
function block(src, start, open, close) {
  const i = src.indexOf(start); assert.ok(i >= 0, 'nao achei: ' + start);
  let d = 0;
  for (let k = src.indexOf(open, i); k < src.length; k++) {
    if (src[k] === open) d++; else if (src[k] === close && --d === 0) return src.slice(i, k + 1);
  }
  assert.fail('bloco sem fecho: ' + start);
}

const panel = read('app/src/main/assets/control.html');
const trSrc = block(panel, 'const EN = {', '{', '}') + ';\n' + block(panel, 'const RULES = [', '[', ']') + ';\n' + block(panel, 'function tr(s)', '{', '}');
const makeTr = lang => new Function('LANG', trSrc + '\nreturn {EN, RULES, tr};')(lang);

test('painel em portugues nao muda nada', () => {
  const {tr} = makeTr('pt');
  assert.equal(tr('Espera automática'), 'Espera automática');
});

test('painel em ingles traduz frases inteiras e frases com pedaco variavel', () => {
  const {tr} = makeTr('en');
  assert.equal(tr('Espera automática'), 'Auto standby');
  assert.equal(tr('a cada 0,5 s'), 'every 0.5 s');
  assert.equal(tr('3 arquivo(s) · 12 MB'), '3 file(s) · 12 MB');
  assert.equal(tr('■ Parar  00:12  ·  4.2 MB'), '■ Stop  00:12  ·  4.2 MB');
  assert.equal(tr('Salva em Movies/AfincCam. Grava em H.264 1280×720 a 10 Mb/s.'), 'Saves to Movies/AfincCam. Records in H.264 1280×720 at 10 Mb/s.');
  assert.equal(tr('Última: a.mp4. Grava em H.265 3840×2160 a 50 Mb/s (o mesmo vídeo da transmissão).'),
    'Last: a.mp4. Records in H.265 3840×2160 at 50 Mb/s (the same video as the stream).');
  assert.equal(tr('Telefone (bottom)'), 'Phone (bottom)');
});

test('painel em ingles preserva espacos e o que nao conhece', () => {
  const {tr} = makeTr('en');
  assert.equal(tr('  Câmera  '), '  Camera  ');
  assert.equal(tr('Meu preset de palco'), 'Meu preset de palco');
  assert.equal(tr(''), '');
  assert.equal(tr(null), null);
});

test('nenhuma traducao do painel ficou vazia ou igual a chave por engano', () => {
  const {EN} = makeTr('en');
  const same = new Set(['offline', 'Manual']);                      // palavras iguais nos dois idiomas, de proposito
  for (const [pt, en] of Object.entries(EN)) {
    assert.ok(typeof en === 'string' && en.trim().length > 0, 'traducao vazia: ' + pt);
    if (!same.has(pt)) assert.notEqual(en, pt, 'traducao igual ao original: ' + pt);
    assert.ok(!/[áàâãéêíóôõúç]/i.test(en), 'traducao ainda com acento (ficou em portugues?): ' + pt + ' -> ' + en);
  }
});

// ---- reducao de imagem do decodificador
const dec = read('windows/AfincCam.App/web/decoder.html');
const {axis, scalePlane} = new Function(block(dec, 'function axis(dst, src)', '{', '}') + '\n' + block(dec, 'function scalePlane(', '{', '}') + '\nreturn {axis, scalePlane};')();

function gradient(w, h) { const s = new Uint8Array(w * h); for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) s[y * w + x] = Math.round(x / (w - 1) * 200 + y / (h - 1) * 55); return s; }
function maxError(d, w, h) { let m = 0; for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) m = Math.max(m, Math.abs(d[y * w + x] - (x / (w - 1) * 200 + y / (h - 1) * 55))); return m; }

for (const [sw, sh, dw, dh] of [[1920, 1080, 1280, 720], [1280, 720, 1920, 1080], [1920, 1080, 576, 324], [1080, 1920, 404, 720]]) {
  test(`reducao ${sw}x${sh} -> ${dw}x${dh} preserva um gradiente`, () => {
    const d = new Uint8Array(dw * dh), [xi, xw] = axis(dw, sw);
    scalePlane(gradient(sw, sh), 0, sw, 1, sw, sh, d, 0, dw, 1, dw, dh, xi, xw);
    assert.ok(maxError(d, dw, dh) < 1.5, 'erro maximo ' + maxError(d, dw, dh));
  });
}

test('reducao nunca le fora da origem', () => {
  for (const [dst, src] of [[1280, 1920], [1920, 1280], [3, 2], [2, 3], [640, 641]]) {
    const [idx, w] = axis(dst, src);
    for (let i = 0; i < dst; i++) { assert.ok(idx[i] >= 0 && idx[i] + 1 <= src - 1, `coluna ${i} de ${dst}<-${src}: ${idx[i]}`); assert.ok(w[i] >= 0 && w[i] <= 4); }
  }
});

test('reducao de cor intercalada (NV12) mantem os dois canais separados', () => {
  const sw = 8, sh = 4, dw = 4, dh = 2;                              // em amostras de cor
  const src = new Uint8Array(sw * 2 * sh); for (let i = 0; i < sw * sh; i++) { src[2 * i] = 50; src[2 * i + 1] = 200; }
  const dst = new Uint8Array(dw * 2 * dh), [xi, xw] = axis(dw, sw);
  scalePlane(src, 0, sw * 2, 2, sw, sh, dst, 0, dw * 2, 2, dw, dh, xi, xw);
  scalePlane(src, 1, sw * 2, 2, sw, sh, dst, 1, dw * 2, 2, dw, dh, xi, xw);
  for (let i = 0; i < dw * dh; i++) { assert.equal(dst[2 * i], 50); assert.equal(dst[2 * i + 1], 200); }
});
