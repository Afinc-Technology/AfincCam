// Aponta a fonte "Afinc Cam" para outra URL (ou so recarrega). Uso: node obs-seturl.mjs <url>
const url = process.argv[2];
const ws = new WebSocket('ws://127.0.0.1:4455', 'obswebsocket.json');
ws.addEventListener('error', () => { console.error('OBS fora do ar'); process.exit(2); });
ws.addEventListener('message', e => { const m = JSON.parse(e.data);
  if (m.op === 0) ws.send(JSON.stringify({ op: 1, d: { rpcVersion: 1 } }));
  else if (m.op === 2) ws.send(JSON.stringify({ op: 6, d: { requestType: 'SetInputSettings', requestId: 'a', requestData: { inputName: (process.env.AFINCCAM_SOURCE || 'Afinc Cam'), overlay: true, inputSettings: { url } } } }));
  else if (m.op === 7) { console.log(m.d.requestStatus.result ? 'url -> ' + url : 'falhou'); process.exit(0); } });
