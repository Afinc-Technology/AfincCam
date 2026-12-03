# Afinc Cam

Transforma um telefone Android na câmera do OBS, com baixa latência, controles de câmera profissional
e gravação local. Gratuito e de código aberto, feito pela [Afinc Technology](https://www.afinc.com.br/).

```
Telefone                                              PC
Camera2 → OpenGL → H.264 (hardware) → :8080  ── USB ou Wi-Fi ──►  OBS
          │                                                       ├ fonte de Navegador  /receiver
          └ monitor na tela do telefone                           └ dock de Navegador   /dock
```

Não instala plugin nem driver no PC: o OBS recebe a imagem por uma fonte de Navegador e os controles
ficam num dock dentro dele. Só usa TCP, então funciona por cabo USB (`adb forward`) ou pela rede local.

## O que faz

**No OBS**
- Vídeo em H.264 por hardware, sem buffer em nenhuma etapa, com medição de latência ao vivo.
- Dock de controles: lente, zoom, exposição (automática ou ISO/obturador), balanço de branco, foco,
  flash, cor, nitidez, resolução, fps e bitrate.
- Desfoque de fundo feito no telefone (segmentação por IA), liga e desliga sem mexer no OBS.
- Presets de câmera salvos no telefone.

**No telefone**
- Controles manuais na tela: ISO, obturador (velocidade, ângulo ou presets anti-flicker de 50/60 Hz),
  compensação de exposição, balanço de branco em Kelvin com matiz, foco, zoom e travas de exposição e de branco.
- Cada controle abre uma roleta na borda direita, com vibração a cada valor; foco por toque, com trava no
  toque longo.
- Presets salvos no próprio telefone (os mesmos do dock) e reset dos controles de imagem.
- Cabeçalho com timecode, espaço livre (e o tempo de gravação que ele comporta) e bateria.
- Monitor ao vivo em tela cheia com ferramentas de enquadramento e foco: grade de terços, guias de proporção
  (16:9, 9:16, 1:1, 4:5), áreas seguras, nível de horizonte, focus peaking, zebra, false color, histograma e medidor de áudio.
- Foco e exposição por toque, toque duplo volta ao foco contínuo, pinça dá zoom.
- Gravação local em MP4 (`Movies/AfincCam`), com áudio opcional do telefone. Pode ser o mesmo vídeo
  enviado ao OBS ou ter qualidade própria: 720p, 1080p ou 4K, com bitrate à parte, enquanto o OBS
  continua recebendo a transmissão leve.
- Áudio do microfone do telefone no OBS, atrasado o mesmo tanto que o vídeo para ficar em sincronia. Toca por um
  único reprodutor contínuo e é fechado quando o microfone é desligado.
- Estabilização eletrônica, liga e desliga.
- Lupa de foco (amplia o monitor 3× em volta do ponto de foco) e zebra com nível ajustável (segure o botão ZEBRA).
- Áudio: ganho de −12 a +24 dB e escolha da entrada (microfone do aparelho, USB, fone com fio), segurando o botão
  ÁUDIO ou pelo painel.
- Claquete: com a cena ligada, cena e tomada entram no nome do arquivo (`AfincCam_C02_T03_…`) e a tomada avança
  sozinha a cada gravação.
- Temperatura da bateria ao lado do espaço livre, com aviso quando o aparelho esquenta.
- Confirmações desenhadas no próprio app, para funcionarem também pelo espelho do painel.
- Waveform e vectorscope (com a linha do tom de pele), além do histograma.
- Balanço de branco pelo cartão: aponte para um cartão cinza ou branco e o app acerta temperatura e matiz.
- Foco que acompanha o rosto, escala de distância no foco manual (metros e centímetros) e transição de foco
  entre dois pontos marcados, em 1, 2 ou 4 segundos.
- Redução de ruído e nitidez da câmera em três níveis; aviso quando o ISO passa do ganho analógico do sensor.
- Pré-gravação (guarda 3, 5 ou 10 s antes de apertar gravar), timelapse e foto do quadro atual.
- Teclas de volume configuráveis: gravar, zoom contínuo ou foco contínuo.
- Segurar o dedo na tela abre um menu para ligar ou desligar a câmera, travar o foco no ponto e apagar a tela.
- Com a câmera desligada (ou o telefone ausente), o OBS e a câmera do Windows recebem uma animação de espera no
  lugar da imagem. Na fonte do OBS, `?wait=0` no endereço volta ao fundo transparente.
- Espera automática: sem ninguém vendo a imagem, gravando ou mexendo por um tempo (10 min por padrão; ajustável ou
  desligável no painel e no menu de segurar), a câmera se desliga para poupar bateria e volta sozinha quando alguém
  passa a ver ou toca no telefone. Uma fonte do OBS fora de cena conta como "ninguém vendo".
- Prévia no painel: o vídeo transmitido (sem os controles) ou a tela do telefone, com uma chave para alternar.
- Gravações e fotos listadas no painel, para baixar para o computador ou apagar.
- Comandos por endereço, para botões externos (Stream Deck etc.): `http://127.0.0.1:8080/do?t=rec_toggle`,
  `cam_toggle`, `lens_next`, `photo`, `preset_index&n=1`, `preset_load&name=...`, `set&k=zoom&v=2`.
- Tally: moldura vermelha e "NO AR" quando a câmera está na saída de programa do OBS (com o Afinc Cam para
  Windows rodando).
- Gravação em H.264 ou H.265.
- Perfil de imagem plano (curva logarítmica, aplicada pela própria câmera quando o aparelho permite) e LUTs 3D:
  uma Rec.709 embutida e arquivos `.cube` importados pelo telefone ou pelo dock. A LUT aparece no monitor e,
  se pedido, também na transmissão e na gravação.
- Trava de toque e desligamento da tela para sessões longas.

**Câmeras de acordo com o aparelho.** As lentes são descobertas em tempo de execução (principal,
ultrawide, tele, macro, frontal), inclusive as que o fabricante não anuncia na lista pública.
A imagem acompanha a orientação do telefone: em pé transmite vertical, deitado transmite horizontal.

## Como usar

1. Instale o APK no telefone (veja [Compilar](#compilar)) e abra o app; permita câmera e microfone.
2. Ligue o telefone ao PC:
   - **USB:** ative a depuração USB e rode `adb forward tcp:8080 tcp:8080`.
   - **Wi-Fi:** use o endereço que o app mostra, no lugar de `127.0.0.1`.
3. No OBS, adicione uma fonte de **Navegador** com a URL `http://127.0.0.1:8080/receiver`.
   Ou rode `node tools/obs-setup.mjs`, que cria a fonte "Afinc Cam" na cena atual.
4. Para os controles: **Docks → Docks de navegador personalizados** → URL `http://127.0.0.1:8080/dock`.

Para não repetir o passo 2 a cada conexão, deixe `node tools/cam-helper.mjs` rodando: ele refaz o túnel
USB, abre o app no telefone, recarrega a fonte quando a câmera volta e ajusta o tamanho dela quando o
telefone gira. O helper e o `obs-setup` falam com o OBS pelo servidor WebSocket dele
(**Ferramentas → Configurações do servidor WebSocket**, porta 4455, sem autenticação).

## Afinc Cam para Windows: instalar e usar

Um instalador único (`AfincCam-Setup.exe`) deixa tudo pronto no PC, sem terminal e sem depender do OBS:

1. Rode o `AfincCam-Setup.exe` e aprove o aviso do Windows. Ele instala o aplicativo, registra a câmera
   **Afinc Cam** e baixa o .NET se o computador ainda não tiver.
2. Instale o app no telefone: pelo menu do ícone na bandeja (**Instalar o app no telefone**, com o cabo e a
   depuração USB ligada) ou copiando o `AfincCam.apk` para o telefone.
3. Abra o Afinc Cam no telefone. O PC o encontra sozinho:
   - por **Wi-Fi**, com os dois na mesma rede: na primeira vez o PC pede o código de 6 dígitos que o telefone mostra;
   - por **USB**, com a depuração USB ligada (sem código).

O que o aplicativo faz:

- **Câmera "Afinc Cam"** em qualquer programa (Teams, Meet, Zoom, Câmera do Windows, OBS), enquanto o telefone
  estiver conectado. O vídeo só é decodificado quando algum programa está usando a câmera.
- **Painel** com todos os controles, o espelho clicável da tela do telefone e os botões de ligar/desligar a
  **câmera** e a **tela** do telefone. Pelo cabo, a tela apaga de verdade e a câmera continua transmitindo.
- **OBS** (opcional): o menu da bandeja cria a fonte "Afinc Cam" na cena atual, e o aplicativo mantém o tamanho
  dela igual ao da transmissão (em pé ou deitado).
- Inicia com o Windows e fica na bandeja.
- A câmera "Afinc Cam" oferece 1280×720 e 1920×1080 a 30 fps; dois formatos em pé (576×1024 e 1152×2048) podem ser
  ligados no menu da bandeja ("Formatos da câmera do Windows"). A redução e a conversão da imagem são feitas pela
  placa de vídeo.
- A rede é opcional: por padrão só o cabo USB conecta. Para usar por Wi-Fi, ligue em CONEXÃO no telefone e marque
  "Conectar também por Wi-Fi" no menu da bandeja.
- O painel mostra a temperatura e a bateria do telefone, e o ícone da bandeja mostra o formato em uso e quantos
  quadros por segundo a câmera está entregando.
- Pela rede, a conversa com o telefone é cifrada (veja "Limitações conhecidas").
- Atalhos de teclado que valem em qualquer programa: Ctrl+Alt+Shift+R grava, +C liga/desliga a câmera, +L troca a
  lente, +F tira foto, +1 a +4 aplicam os quatro primeiros presets. Trocam-se em
  `%LOCALAPPDATA%\AfincCam\config.json`.
- Preset por cena: ao trocar de cena no OBS, se existir um preset com o mesmo nome da cena, ele é aplicado.
- Som do telefone no Windows: o menu da bandeja toca o microfone do telefone numa saída de som à sua escolha.
  Apontado para um cabo de áudio virtual (por exemplo o VB-CABLE), a outra ponta do cabo vira microfone no Meet,
  Teams e Zoom. O Afinc Cam não instala um microfone próprio: o Windows só aceita driver de áudio assinado pela
  Microsoft.

Limites: Windows 11; a câmera é só vídeo, a 30 fps; os formatos em pé têm larguras fora do comum de propósito
(programas que leem por DirectShow, como o OBS, entortam a imagem em 720 e 1080 de largura); os primeiros instantes depois de abrir a
câmera (cerca de um quarto de segundo) saem pretos; ao acender a tela pelo PC o telefone volta na tela de bloqueio (em Xiaomi, a permissão
"Mostrar na tela de bloqueio" do app evita isso); o instalador ainda não é assinado, então o Windows mostra o
aviso do SmartScreen.

Para quem desenvolve: `windows\montar-instalador.cmd` gera o Setup em `windows\dist` (precisa do .NET 10 SDK,
do Inno Setup 6, do adb e do APK compilado). O driver é baseado no exemplo
[VCamNetSample](https://github.com/smourier/VCamNetSample) (MIT), de Simon Mourier.

## Latência

Medida em um POCO F4 (Snapdragon 870) ligado por USB, a 30 fps:

| Etapa | Tempo |
|---|---|
| sensor → GPU do telefone (pipeline da câmera) | ~75 ms |
| codificar | ~10 ms |
| USB até o PC | ~8 ms |
| decodificar no OBS | ~6 ms |
| pintar | ~15 ms |
| **total até a pintura** | **~105–130 ms** (720p), ~140 ms (1080p) |

O último trecho é a estimativa do próprio navegador, não uma medição câmera-a-tela, e o preview do OBS
soma o atraso dele. A maior parte do tempo é gasta dentro do telefone, antes de transmitir.
Para medir no seu equipamento: `node tools/cam.mjs watch 10`.

## Compilar

Requisitos: JDK 17 e Android SDK 34. No Windows, `tools\setup-toolchain.ps1` instala os dois sem
Android Studio.

```
./gradlew assembleDebug          # gera app/build/outputs/apk/debug/app-debug.apk
tools\build-deploy.ps1           # Windows: compila, instala por USB e inicia
```

Em aparelhos Xiaomi/HyperOS a instalação por USB só funciona com a tela desbloqueada e a opção
**Instalar via USB** ligada nas opções do desenvolvedor.

## Ferramentas (`tools/`)

| Arquivo | Para quê |
|---|---|
| `cam-helper.mjs` | mantém túnel USB, app e fonte do OBS de pé |
| `cam.mjs` | `state`, `watch [s]`, `set <chave> <valor>` pela linha de comando |
| `obs-setup.mjs` | cria a fonte no OBS; `--substituir "Nome"` entra no lugar de outra fonte |
| `build-deploy.ps1`, `setup-toolchain.ps1` | build e ambiente no Windows |
| `dev-serve.mjs` | serve as páginas localmente para editar sem recompilar |
| `wincam.cmd`, `wincam/` | telefone como câmera do Windows, sem o OBS aberto |

Variáveis: `AFINCCAM_SOURCE` (nome da fonte no OBS), `AFINCCAM_OBS`, `AFINCCAM_PORT`.

## Limitações conhecidas

- 10 bits/HDR e 120 fps não entram no POCO F4: a câmera dele não oferece perfis de faixa dinâmica, e os 120 fps
  só existem num modo de alta velocidade que não aceita os controles manuais.
- A pré-gravação só vale quando a gravação é o mesmo vídeo da transmissão (qualidade "= OBS") e não traz som no
  trecho anterior ao toque. O timelapse grava sem som.
- A foto sai no tamanho do vídeo que a câmera está entregando (1080p, ou 4K com a gravação em 4K), não na
  resolução total do sensor.

- Testado em **um** aparelho (POCO F4, Android 14). A descoberta de lentes e os controles manuais
  dependem do que cada fabricante expõe; relatos de outros modelos são bem-vindos.
- Bitrate alto aumenta a latência quando o OBS decodifica por software: num teste em 720p, 27 Mb/s levou a
  ~470 ms com descartes, contra ~160 ms a 6–12 Mb/s. Para uso ao vivo, fique em 6–12 Mb/s.
- O balanço de branco em Kelvin depende da calibração de cor que o sensor publica; sem ela, o app usa um
  ajuste relativo (mais frio/mais quente).
- Pela rede, só entra quem foi pareado: o telefone mostra um código de 6 dígitos, o computador o informa uma vez e
  recebe uma chave própria (guardada cifrada no Windows). Cinco códigos errados travam as tentativas por um minuto;
  **CONEXÃO → NOVO CÓDIGO** no telefone desfaz todos os pareamentos. Pelo cabo USB não há código.
- Pela rede, o Afinc Cam para Windows fala com o telefone por um canal cifrado (porta 8444: troca de chaves ECDH
  P-256, AES-256-GCM, chaves amarradas à chave do pareamento, que nunca passa pela rede). O momento de digitar o
  código é protegido contra quem escuta, mas não contra alguém que se ponha no meio da conexão naquele instante:
  pareie numa rede sua. A porta 8080 continua aberta sem cifra para um navegador de outro computador que tenha
  pareado direto; quem usa só o aplicativo do Windows não passa por ela.
- Por Wi-Fi, a fonte do OBS e o painel devem usar o endereço local do Afinc Cam para Windows
  (`http://127.0.0.1:8080`); o navegador só libera o decodificador de vídeo em endereço local.
- Se o OBS desligar a aceleração do navegador para a sua placa de vídeo, o custo de decodificação
  fica na CPU; o receiver já usa o caminho mais barato (`<video>`), mas 1080p pode pesar.
- O áudio no OBS depende de a fonte de Navegador estar com **Controlar áudio via OBS** marcado
  (o `obs-setup` já cria assim); sem isso ele sai no alto-falante do PC.
- Ainda não verificados em aparelho: flash, modo Wi-Fi e
  sessões longas (aquecimento).

## Licença

[MIT](LICENSE). O desfoque de fundo usa o Google ML Kit (Selfie Segmentation), distribuído sob os
termos do próprio ML Kit.
