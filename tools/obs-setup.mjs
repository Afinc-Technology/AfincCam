// Cria a fonte "Afinc Cam" no OBS (fonte de Navegador apontando para o app).
//
//   node obs-setup.mjs                      cria na cena atual, ocupando a tela
//   node obs-setup.mjs --substituir "Nome"  entra em toda cena que usa a fonte "Nome", na mesma posicao,
//                                           e oculta a antiga (que fica como reserva)
//   --dry  so mostra o que faria
//
// Precisa do OBS aberto com Ferramentas > Servidor WebSocket ligado (porta 4455, sem autenticacao).
const args = process.argv.slice(2);
const DRY = args.includes('--dry');
const iSub = args.indexOf('--substituir');
const OLD = iSub >= 0 ? args[iSub + 1] : null;
const NAME = process.env.AFINCCAM_SOURCE || 'Afinc Cam';
const URL_RX = `http://127.0.0.1:${process.env.AFINCCAM_PORT || 8080}/receiver?fit=cover`;
const OBS = process.env.AFINCCAM_OBS || 'ws://127.0.0.1:4455';

const ws = new WebSocket(OBS, 'obswebsocket.json');
let n = 0; const pend = new Map();
const rq = (t, d = {}) => { const id = 'r' + (++n); return new Promise((res, rej) => { pend.set(id, { res, rej }); ws.send(JSON.stringify({ op: 6, d: { requestType: t, requestId: id, requestData: d } })); }); };
const SETTINGS = { is_local_file: false, url: URL_RX, width: 1280, height: 720, fps_custom: true, fps: 60, shutdown: false, restart_when_active: false, reroute_audio: true, css: '' };

ws.addEventListener('error', () => { console.error('OBS fora do ar em ' + OBS); process.exit(2); });
ws.addEventListener('message', async e => {
  const m = JSON.parse(e.data);
  if (m.op === 0) { ws.send(JSON.stringify({ op: 1, d: { rpcVersion: 1 } })); return; }
  if (m.op === 7) { const x = pend.get(m.d.requestId); if (!x) return; pend.delete(m.d.requestId); m.d.requestStatus.result ? x.res(m.d.responseData || {}) : x.rej(m.d.requestStatus); return; }
  if (m.op !== 2) return;
  try {
    let exists = (await rq('GetInputList')).inputs.some(x => x.inputName === NAME);
    const add = async sc => {
      if (!exists) { exists = true; return (await rq('CreateInput', { sceneName: sc, inputName: NAME, inputKind: 'browser_source', inputSettings: SETTINGS })).sceneItemId; }
      return (await rq('CreateSceneItem', { sceneName: sc, sourceName: NAME })).sceneItemId;
    };
    if (!OLD) {
      const sc = (await rq('GetCurrentProgramScene')).currentProgramSceneName;
      const has = (await rq('GetSceneItemList', { sceneName: sc })).sceneItems.some(x => x.sourceName === NAME);
      console.log(`[${sc}] ` + (has ? 'ja tem a fonte' : 'criar a fonte'));
      if (!has && !DRY) {
        const v = await rq('GetVideoSettings');
        const id = await add(sc);
        await rq('SetSceneItemTransform', { sceneName: sc, sceneItemId: id, sceneItemTransform: {
          positionX: 0, positionY: 0, alignment: 5, boundsType: 'OBS_BOUNDS_SCALE_INNER', boundsAlignment: 0, boundsWidth: v.baseWidth, boundsHeight: v.baseHeight } });
      }
    } else {
      let found = 0;
      for (const { sceneName: sc } of (await rq('GetSceneList')).scenes) {
        const items = (await rq('GetSceneItemList', { sceneName: sc })).sceneItems;
        const old = items.find(x => x.sourceName === OLD);
        if (!old) continue;
        found++;
        let cur = items.find(x => x.sourceName === NAME);
        console.log(`[${sc}] ` + (cur ? 'ja tem a fonte' : `entrar no lugar de "${OLD}"`));
        if (DRY) continue;
        if (!cur) cur = { sceneItemId: await add(sc) };
        const t = old.sceneItemTransform;
        await rq('SetSceneItemTransform', { sceneName: sc, sceneItemId: cur.sceneItemId, sceneItemTransform: {
          positionX: t.positionX, positionY: t.positionY, alignment: t.alignment, rotation: 0,
          boundsType: t.boundsType === 'OBS_BOUNDS_NONE' ? 'OBS_BOUNDS_SCALE_OUTER' : t.boundsType, boundsAlignment: 0,
          boundsWidth: Math.max(1, t.boundsWidth || t.width), boundsHeight: Math.max(1, t.boundsHeight || t.height) } });
        const io = (await rq('GetSceneItemIndex', { sceneName: sc, sceneItemId: old.sceneItemId })).sceneItemIndex;
        const inw = (await rq('GetSceneItemIndex', { sceneName: sc, sceneItemId: cur.sceneItemId })).sceneItemIndex;
        if (inw !== io + 1) await rq('SetSceneItemIndex', { sceneName: sc, sceneItemId: cur.sceneItemId, sceneItemIndex: inw > io ? io + 1 : io });
        await rq('SetSceneItemEnabled', { sceneName: sc, sceneItemId: old.sceneItemId, sceneItemEnabled: false });
      }
      if (!found) console.log(`nenhuma cena usa a fonte "${OLD}"`);
    }
    console.log(DRY ? '(simulacao: nada foi alterado)' : 'pronto');
  } catch (err) { console.error('falhou:', JSON.stringify(err)); }
  ws.close(); process.exit(0);
});
