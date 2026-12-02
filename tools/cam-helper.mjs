// Mantem a camera do telefone disponivel para o OBS sem ninguem mexer:
//  - refaz o tunel USB (adb forward) sempre que o telefone aparece;
//  - abre o app no telefone se ele nao estiver respondendo;
//  - manda o OBS recarregar a fonte quando a camera volta (a pagina vem do telefone);
//  - sobe o Afinc Cam para Windows (bandeja), que cria a camera "Afinc Cam" quando o telefone esta plugado;
//    sem ele instalado, cai no modo antigo: alimenta a "OBS Virtual Camera" enquanto o telefone esta plugado.
// Uso: node cam-helper.mjs            (fica rodando; Ctrl+C encerra)
//      node cam-helper.mjs --once     (uma passada, para diagnostico)
import { execFile, spawn } from 'node:child_process';
import { existsSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

// Ajustaveis por variavel de ambiente: AFINCCAM_SOURCE (nome da fonte no OBS), AFINCCAM_OBS, AFINCCAM_PORT.
const PORT = +(process.env.AFINCCAM_PORT || 8080);
const PKG = 'br.com.afinc.cam';
const SOURCE = process.env.AFINCCAM_SOURCE || 'Afinc Cam';
const OBS = process.env.AFINCCAM_OBS || 'ws://127.0.0.1:4455';
const ONCE = process.argv.includes('--once');

// Instancia unica: a porta 8091 serve de trava (o atalho do boot e uma execucao manual nao brigam).
if (!ONCE) {
  const net = await import('node:net');
  await new Promise(res => {
    const lock = net.createServer().once('error', () => { console.log('cam-helper ja esta rodando'); process.exit(0); })
      .listen(8091, '127.0.0.1', () => { globalThis.__lock = lock; res(); });
  });
}

const sh = (cmd, args) => new Promise(res =>
  execFile(cmd, args, { timeout: 8000, windowsHide: true }, (err, out) => res(err ? null : String(out).trim())));
const log = (...a) => console.log(new Date().toLocaleTimeString(), ...a);

async function phoneUp() {
  try {
    const r = await fetch(`http://127.0.0.1:${PORT}/state`, { signal: AbortSignal.timeout(1500) });
    return r.ok ? await r.json() : null;
  } catch { return null; }
}

function obsRefresh(requestType = 'PressInputPropertiesButton', requestData = { inputName: SOURCE, propertyName: 'refreshnocache' }) {
  return new Promise(res => {
    let done = false; const end = v => { if (!done) { done = true; try { ws.close(); } catch {} res(v); } };
    let ws; try { ws = new WebSocket(OBS, 'obswebsocket.json'); } catch { return res(false); }
    setTimeout(() => end(false), 4000);
    ws.addEventListener('error', () => end(false));
    ws.addEventListener('message', e => {
      const m = JSON.parse(e.data);
      if (m.op === 0) ws.send(JSON.stringify({ op: 1, d: { rpcVersion: 1 } }));
      else if (m.op === 2) ws.send(JSON.stringify({ op: 6, d: { requestType, requestId: 'r', requestData } }));
      else if (m.op === 7) end(!!m.d.requestStatus.result);
    });
  });
}

// O OBS so redimensiona a fonte de navegador com as configuracoes completas (overlay parcial e ignorado).
function obsResize(width, height) {
  return new Promise(res => {
    let done = false, ws; const end = v => { if (!done) { done = true; try { ws.close(); } catch {} res(v); } };
    try { ws = new WebSocket(OBS, 'obswebsocket.json'); } catch { return res(false); }
    setTimeout(() => end(false), 4000);
    ws.addEventListener('error', () => end(false));
    ws.addEventListener('message', e => {
      const m = JSON.parse(e.data);
      if (m.op === 0) ws.send(JSON.stringify({ op: 1, d: { rpcVersion: 1 } }));
      else if (m.op === 2) ws.send(JSON.stringify({ op: 6, d: { requestType: 'GetInputSettings', requestId: 'g', requestData: { inputName: SOURCE } } }));
      else if (m.op === 7 && m.d.requestId === 'g') {
        if (!m.d.requestStatus.result) return end(false);
        const cur = m.d.responseData.inputSettings;
        ws.send(JSON.stringify({ op: 6, d: { requestType: 'SetInputSettings', requestId: 's',
          requestData: { inputName: SOURCE, overlay: false, inputSettings: { ...cur, width, height } } } }));
      } else if (m.op === 7 && m.d.requestId === 's') end(!!m.d.requestStatus.result);
    });
  });
}

// Camera do Windows: so enquanto o telefone esta no USB com a camera no ar. Desligar: AFINCCAM_WINCAM=0.
const WINCAM = fileURLToPath(new URL('./wincam/bin/Release/net10.0-windows/afinccam-wincam.exe', import.meta.url));
const WINCAM_ON = process.env.AFINCCAM_WINCAM !== '0' && process.platform === 'win32';
let wincam = null, downCount = 0, warnedExe = false;
// Aplicativo proprio (windowsinstalar.cmd): tem driver proprio e se vira sozinho; aqui so garantimos que esta de pe.
const APP = (process.env.ProgramFiles || 'C:/Program Files') + '/AfincCam/app/AfincCam.exe';
const NATIVE = WINCAM_ON && existsSync(APP);
if (NATIVE && !ONCE) { try { spawn(APP, ['--tray'], { detached: true, stdio: 'ignore', windowsHide: true }).unref(); log('Afinc Cam para Windows na bandeja'); } catch (e) { log('nao abri o Afinc Cam para Windows:', e.message); } }
function wincamStart() {
  if (wincam || !WINCAM_ON || NATIVE) return;
  if (!existsSync(WINCAM)) { if (!warnedExe) { warnedExe = true; log('camera do Windows: rode tools\wincam.cmd uma vez para compilar'); } return; }
  wincam = spawn(WINCAM, ['127.0.0.1:' + PORT], { windowsHide: true, stdio: 'ignore' });
  wincam.on('exit', () => { wincam = null; });
  wincam.on('error', () => { wincam = null; });
  log('camera do Windows ligada (OBS Virtual Camera)');
}
function wincamStop() {
  if (!wincam) return;
  try { wincam.kill(); } catch {}
  wincam = null;
  log('camera do Windows solta');
}
process.on('exit', () => { try { wincam?.kill(); } catch {} });
for (const sig of ['SIGINT', 'SIGTERM']) process.on(sig, () => process.exit(0));

let wasUp = false, lastStart = 0, noRx = 0, dims = '';

async function pass() {
  const dev = (await sh('adb', ['get-state'])) === 'device';
  if (dev) await sh('adb', ['forward', `tcp:${PORT}`, `tcp:${PORT}`]);
  let st = await phoneUp();
  if (!st && dev && Date.now() - lastStart > 15000) {
    lastStart = Date.now();
    log('app sem resposta; abrindo no telefone');
    await sh('adb', ['shell', 'am', 'start', '-n', `${PKG}/.MainActivity`]);
  }
  const up = !!st;
  if (up && !wasUp) { log('camera no ar; recarregando a fonte no OBS:', await obsRefresh() ? 'ok' : 'OBS fora ou fonte ausente'); noRx = 0; }
  if (!up && wasUp) log(dev ? 'camera caiu' : 'telefone desconectado');
  // pagina de erro presa no OBS: camera no ar mas nenhum receptor por um tempo -> recarrega
  if (up && st.live && st.live.receivers === 0) { if (++noRx === 5) { log('sem receptor; recarregando fonte:', await obsRefresh() ? 'ok' : 'falhou'); noRx = 0; } }
  else noRx = 0;
  // vertical/horizontal: a fonte do OBS assume o mesmo tamanho da transmissao
  if (up && st.live && st.live.w && st.live.h) {
    const d = st.live.w + 'x' + st.live.h;
    if (d !== dims) {
      const ok = await obsResize(st.live.w, st.live.h);
      log('transmissao em', d, '- fonte do OBS ajustada:', ok ? 'ok' : 'falhou');
      if (ok) dims = d;
    }
  }
  // camera do Windows: liga com o telefone plugado e a camera no ar; solta depois de ~6 s sem telefone
  if (!ONCE) {
    if (dev && up) { downCount = 0; wincamStart(); }
    else if (++downCount >= 3) wincamStop();
  }
  wasUp = up;
  return { dev, up, st };
}

if (ONCE) {
  const r = await pass();
  console.log(JSON.stringify({ telefone: r.dev, app: r.up, live: r.st?.live ?? null }, null, 1));
  process.exit(0);
}
log('cam-helper rodando');
for (;;) { try { await pass(); } catch (e) { log('erro', e.message); } await new Promise(r => setTimeout(r, 2000)); }
