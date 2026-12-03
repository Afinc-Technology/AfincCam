// Confere que toda frase marcada para traducao no aplicativo do Windows tem entrada na tabela (Lang.cs).
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';

const dir = new URL('../../windows/AfincCam.App/', import.meta.url);
const LIT = '("(?:[^"\\\\]|\\\\.)*")';

test('Windows: toda frase em L.T() tem traducao', () => {
  const lang = fs.readFileSync(new URL('Lang.cs', dir), 'utf8');
  const keys = new Set([...lang.matchAll(new RegExp('\\[' + LIT + '\\]\\s*=', 'g'))].map(m => m[1]));
  let used = 0;
  for (const f of fs.readdirSync(dir).filter(f => f.endsWith('.cs') && f !== 'Lang.cs')) {
    const src = fs.readFileSync(new URL(f, dir), 'utf8');
    for (const m of src.matchAll(new RegExp('L\\.T\\(' + LIT + '\\)', 'g'))) { used++; assert.ok(keys.has(m[1]), f + ': sem traducao para ' + m[1]); }
  }
  assert.ok(used > 40, 'achei poucas frases (' + used + ')');
});

test('Windows: nenhuma traducao ficou vazia ou com acento', () => {
  const lang = fs.readFileSync(new URL('Lang.cs', dir), 'utf8');
  for (const m of lang.matchAll(new RegExp('\\[' + LIT + '\\]\\s*=\\s*' + LIT, 'g'))) {
    assert.ok(m[2].length > 2, 'traducao vazia: ' + m[1]);
    assert.ok(!/[áàâãéêíóôõúç]/i.test(m[2]), 'traducao ainda com acento: ' + m[1] + ' -> ' + m[2]);
  }
});
