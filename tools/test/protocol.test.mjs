// Confere que as constantes de cada lado batem com protocol.json, e que todo comando usado existe la.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';

const root = new URL('../../', import.meta.url);
const read = p => fs.readFileSync(new URL(p, root), 'utf8');
const proto = JSON.parse(read('protocol.json'));
const num = (src, re, what) => { const m = src.match(re); assert.ok(m, 'nao achei ' + what); return +m[1]; };

test('telefone (Proto.kt) bate com protocol.json', () => {
  const kt = read('app/src/main/java/br/com/afinc/cam/Proto.kt');
  assert.equal(num(kt, /HTTP_PORT = (\d+)/, 'HTTP_PORT'), proto.ports.http);
  assert.equal(num(kt, /GUEST_PORT = (\d+)/, 'GUEST_PORT'), proto.ports.guest);
  assert.equal(num(kt, /SECURE_PORT = (\d+)/, 'SECURE_PORT'), proto.ports.secure);
  assert.equal(num(kt, /DISCOVERY_PORT = (\d+)/, 'DISCOVERY_PORT'), proto.ports.discovery);
  assert.equal(num(kt, /MSG_KEY = (\d+)/, 'MSG_KEY'), proto.stream.key);
  assert.equal(num(kt, /MSG_DELTA = (\d+)/, 'MSG_DELTA'), proto.stream.delta);
  assert.equal(num(kt, /MSG_AUDIO = (\d+)/, 'MSG_AUDIO'), proto.stream.audio);
  const cmds = [...kt.matchAll(/const val [A-Z_]+ = "([a-z_]+)"/g)].map(m => m[1]).sort();
  assert.deepEqual(cmds, [...proto.commands].sort());
});

test('todo comando do telefone tem tratamento no servico', () => {
  const kt = read('app/src/main/java/br/com/afinc/cam/Proto.kt');
  const svc = read('app/src/main/java/br/com/afinc/cam/CamService.kt');
  for (const m of kt.matchAll(/const val ([A-Z_]+) = "[a-z_]+"/g)) assert.ok(svc.includes('Proto.Cmd.' + m[1] + ' ->'), 'sem ramo para ' + m[1]);
});

test('Windows (Proto.cs, Shared.cs) bate com protocol.json', () => {
  const cs = read('windows/AfincCam.App/Proto.cs');
  assert.equal(num(cs, /HttpPort = (\d+)/, 'HttpPort'), proto.ports.http);
  assert.equal(num(cs, /SecurePort = (\d+)/, 'SecurePort'), proto.ports.secure);
  assert.equal(num(cs, /DiscoveryPort = (\d+)/, 'DiscoveryPort'), proto.ports.discovery);
  assert.equal(num(read('windows/AfincCam.Source/Shared.cs'), /FeedPort = (\d+)/, 'FeedPort'), proto.ports.feed);
  for (const m of cs.matchAll(/public const string \w+ = "([a-z_]+)"/g)) assert.ok(proto.commands.includes(m[1]), 'comando fora do protocolo: ' + m[1]);
});

test('paginas e scripts so mandam comandos que existem', () => {
  const files = ['app/src/main/assets/control.html', 'app/src/main/assets/receiver.html', 'app/src/main/assets/pair.html',
    'windows/AfincCam.App/web/decoder.html', 'tools/cam.mjs', 'tools/cam-helper.mjs', 'tools/obs-setup.mjs'];
  let seen = 0;
  for (const f of files) {
    const src = read(f);
    for (const m of src.matchAll(/\bt: ?'([a-z_]+)'|"t": ?"([a-z_]+)"|\{"t":"([a-z_]+)"\}/g)) {
      const name = m[1] || m[2] || m[3]; seen++;
      assert.ok(proto.commands.includes(name), f + ' manda um comando fora do protocolo: ' + name);
    }
  }
  assert.ok(seen > 10, 'achei poucos comandos nas paginas (' + seen + '); o teste deixou de enxergar?');
});

test('as paginas usam os tipos de mensagem do protocolo', () => {
  for (const f of ['app/src/main/assets/receiver.html', 'windows/AfincCam.App/web/decoder.html']) {
    const src = read(f);
    assert.ok(src.includes('type === ' + proto.stream.key), f + ': quadro-chave');
    assert.ok(new RegExp('type (===|!==) ' + proto.stream.audio).test(src) || src.includes('type !== ' + proto.stream.delta), f + ': audio');
  }
});
