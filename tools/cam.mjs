// Linha de comando da camera (mesmo protocolo do dock).
//   node cam.mjs set <chave> <valor> [<chave> <valor> ...]
//   node cam.mjs state                 mostra o estado
//   node cam.mjs watch [segundos]      amostra latencia/fps 1x por segundo e resume
const [cmd, ...a] = process.argv.slice(2);
const HOST = process.env.CAM_HOST || '127.0.0.1:8080';
const val = v => v === 'true' ? true : v === 'false' ? false : (v !== '' && !isNaN(+v)) ? +v : v;

if (cmd === 'state') {
  const j = await (await fetch(`http://${HOST}/state`)).json();
  console.log(JSON.stringify({ s: j.s, live: j.live }, null, 1));
} else if (cmd === 'set') {
  const ws = new WebSocket(`ws://${HOST}/control`);
  ws.addEventListener('error', () => { console.error('camera fora do ar'); process.exit(2); });
  ws.addEventListener('open', async () => {
    for (let i = 0; i + 1 < a.length; i += 2) { ws.send(JSON.stringify({ t: 'set', k: a[i], v: val(a[i + 1]) })); await new Promise(r => setTimeout(r, 150)); }
    setTimeout(() => { ws.close(); process.exit(0); }, 400);
  });
} else if (cmd === 'watch') {
  const n = +(a[0] || 10), rows = [];
  for (let i = 0; i < n; i++) {
    try {
      const j = await (await fetch(`http://${HOST}/state`, { signal: AbortSignal.timeout(1500) })).json();
      const l = j.live, st = l.stats || {};
      rows.push({ camFps: l.fps, cam: l.camLat, enc: l.encLat, arr: st.arr, pres: st.pres, dec: st.dec, draw: st.draw, lat: st.lat, max: st.latMax, rxFps: st.fps, drops: st.drops, q: st.q });
    } catch { rows.push({ erro: 'sem resposta' }); }
    await new Promise(r => setTimeout(r, 1000));
  }
  console.table(rows);
  const ok = rows.filter(r => typeof r.lat === 'number' && r.rxFps > 0);
  const avg = k => ok.length ? Math.round(ok.reduce((s, r) => s + (r[k] || 0), 0) / ok.length * 10) / 10 : null;
  console.log('MEDIA  sensor->GPU', avg('cam'), 'ms | sensor->encoder', avg('enc'), 'ms | ->chegou no PC', avg('arr'), 'ms | decodificar', avg('dec'), 'ms | desenhar', avg('draw'),
    'ms | quadro decodificado', avg('lat'), 'ms | PINTADO NA TELA', avg('pres'), 'ms | fps no OBS', avg('rxFps'), '| descartes', ok.length ? ok[ok.length - 1].drops - ok[0].drops : null);
} else {
  console.log('uso: node cam.mjs set <k> <v> ... | state | watch [s]');
}
