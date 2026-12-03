<p align="right"><b>PT-BR</b> · <a href="README.en.md">EN</a></p>

<p align="center"><img src="docs/img/logo.png" width="112" alt="Logo do Afinc Cam"></p>

# Afinc Cam

Transforma um telefone Android em câmera de gravação e transmissão para o OBS, com baixa latência e controles
de câmera profissional. Feito pela [Afinc Technology](https://www.afinc.com.br/).

**100% gratuito, e sempre será. Sem anúncios.** O código é aberto, sob a licença MIT.

```
Telefone                                                  PC
Camera2 → OpenGL → H.264 (hardware) → :8080  ── USB ──►  OBS (fonte de Navegador + dock de controles)
          │                                              Afinc Cam para Windows (câmera "Afinc Cam" + painel)
          ├ monitor na tela, com as ferramentas
          └ gravação local em MP4 (até 4K, H.264 ou H.265)
```

O telefone faz o trabalho pesado: captura, aplica cor e desfoque, codifica por hardware e grava. O computador só
recebe o vídeo pronto, por cabo USB.

## Por que existe

O Afinc Cam nasceu de duas coisas que se encontraram.

A primeira foi uma necessidade: na Afinc Technology, precisávamos de uma câmera boa para gravar, transmitir e
fazer o marketing do [OrquestraShop](https://www.orquestrashop.com.br), nosso produto para vendedores de e-commerce.

A segunda foi um telefone velho, que já não recebia atualizações do fabricante, mas tinha ótimas câmeras. Em vez
de aposentá-lo e comprar uma câmera, a ideia foi dar poderes às que ele já tinha: controle manual de verdade,
ferramentas de monitoração e uma ligação de baixa latência com o OBS.

Se você tem um telefone assim parado numa gaveta, ele provavelmente filma melhor do que a webcam do seu
computador. O Afinc Cam é para aproveitá-lo.

## Como é

Nas imagens abaixo, o quadriculado é o padrão de teste do app, no lugar da imagem da câmera.

A tela do telefone, com as leituras no topo, as ferramentas no rodapé e a roleta de ajuste à direita (aqui, a de ISO):

![Tela do telefone com os controles e a roleta de ISO](docs/img/telefone-controles.jpg)

Com os escopos ligados: histograma e medidor de áudio à esquerda, waveform e vectorscope à direita:

![Tela do telefone com histograma, waveform e vectorscope](docs/img/telefone-escopos.jpg)

O painel do Afinc Cam para Windows (o mesmo que entra como dock no OBS), com a prévia do vídeo transmitido:

<img src="docs/img/painel.jpg" width="380" alt="Painel de controle com a prévia do vídeo transmitido">

## O que você precisa

- **Telefone:** Android 10 ou mais novo, com a depuração USB ligada. Testado em um aparelho (POCO F4, Android 14).
- **Computador:** Windows 11 para o aplicativo e a câmera "Afinc Cam". Só com o OBS, qualquer sistema em que o
  OBS e o `adb` rodem.
- **OBS** 28 ou mais novo, se for transmitir ou gravar por ele.

## Instalar e usar

Baixe o `AfincCam-Setup.exe` e o `AfincCam.apk` na página de [releases](../../releases).

### Com o Afinc Cam para Windows (recomendado)

1. Rode o `AfincCam-Setup.exe`. O instalador ainda não é assinado, então o Windows avisa: escolha "Mais
   informações" → "Executar assim mesmo". Ele instala o aplicativo, registra a câmera **Afinc Cam** e baixa o
   .NET 10 se o computador não tiver.
2. Instale o app no telefone: pelo menu do ícone na bandeja (**Instalar o app no telefone**, com o cabo conectado)
   ou copiando o `AfincCam.apk` para o aparelho.
3. Abra o Afinc Cam no telefone, permita câmera e microfone, e conecte o cabo USB. Na primeira vez o telefone
   pergunta se permite a depuração USB para aquele computador.
4. O ícone na bandeja passa a mostrar "câmera pronta". A câmera **Afinc Cam** aparece em qualquer programa, e o
   painel de controle abre pelo ícone.
5. Para o OBS: ligue o servidor WebSocket dele (**Ferramentas → Configurações do servidor WebSocket**, porta 4455,
   sem autenticação) e use **Adicionar a câmera ao OBS** no menu da bandeja. Para ter os controles dentro do OBS:
   **Docks → Docks de navegador personalizados** → `http://127.0.0.1:8080/dock`.

### Só com o OBS, sem instalar nada no computador

1. Instale o APK no telefone e abra o app.
2. Com a depuração USB ligada, rode `adb forward tcp:8080 tcp:8080`.
3. No OBS, adicione uma fonte de **Navegador** com a URL `http://127.0.0.1:8080/receiver` e marque **Controlar
   áudio via OBS**. Ou rode `node tools/obs-setup.mjs`, que cria a fonte "Afinc Cam" na cena atual.
4. Para os controles: **Docks → Docks de navegador personalizados** → `http://127.0.0.1:8080/dock`.

Para não repetir o passo 2 a cada conexão, deixe `node tools/cam-helper.mjs` rodando: ele refaz o túnel USB, abre
o app no telefone, recarrega a fonte quando a câmera volta e ajusta o tamanho dela quando o telefone gira.

## Recursos

### Imagem e exposição
- ISO e obturador manuais (velocidade, ângulo ou presets anti-flicker de 50/60 Hz), compensação de exposição e
  travas de exposição e de branco. Aviso quando o ISO passa do ganho analógico do sensor.
- Balanço de branco em Kelvin com matiz, ou medido por um cartão cinza ou branco.
- Perfil de imagem plano (curva logarítmica) e LUTs 3D: uma Rec.709 embutida e arquivos `.cube` importados. A LUT
  aparece no monitor e, se pedido, também na transmissão e na gravação.
- Redução de ruído e nitidez da câmera em três níveis; estabilização eletrônica.
- Desfoque de fundo feito no telefone, com cara de lente: borrão em disco, mais forte quanto mais longe da pessoa,
  com a borda acompanhando o contorno da imagem. É simulado (o telefone não mede distância): a pessoa é recortada
  por um modelo, que pode incluir o encosto da cadeira.
- Lentes descobertas em tempo de execução (principal, ultrawide, tele, macro, frontal), inclusive as que o
  fabricante não anuncia. Zoom por pinça ou pela roleta.
- A imagem acompanha a orientação do telefone: em pé transmite vertical, deitado transmite horizontal.

### Foco
- Foco por toque, com trava; toque duplo volta ao foco contínuo.
- Foco manual com escala de distância em metros e centímetros.
- Transição de foco entre dois pontos marcados, em 1, 2 ou 4 segundos.
- Foco que acompanha o rosto.

### Monitoração
- Histograma, waveform, vectorscope (com a linha do tom de pele), zebra com nível ajustável, false color e focus
  peaking.
- Lupa de foco (amplia 3× em volta do ponto de foco).
- Grade de terços, guias de proporção (16:9, 9:16, 1:1, 4:5, 2,39:1), áreas seguras e nível de horizonte.
- Cabeçalho com timecode, espaço livre (e o tempo de gravação que ele comporta), temperatura e bateria.

### Gravação no telefone
- MP4 em `Movies/AfincCam`, em H.264 ou H.265. Pode ser o mesmo vídeo da transmissão ou ter qualidade própria
  (720p, 1080p ou 4K, com bitrate à parte), enquanto o OBS continua recebendo a transmissão leve.
- Pré-gravação (guarda 3, 5 ou 10 s antes de apertar gravar), timelapse e foto do quadro atual.
- Claquete: cena e tomada entram no nome do arquivo (`AfincCam_C02_T03_…`) e a tomada avança sozinha.
- Gravações e fotos listadas no painel, para baixar para o computador ou apagar.

### Áudio
- Microfone do telefone na gravação e, opcionalmente, na transmissão para o OBS, em sincronia com o vídeo.
- Ganho de −12 a +24 dB, limitador e escolha da entrada (microfone do aparelho, USB, fone com fio).
- Medidor de áudio na tela.

### Operação no telefone
- Cada controle abre uma roleta na borda da tela, com vibração a cada valor.
- Presets de câmera salvos no telefone, e reset dos controles de imagem.
- Teclas de volume configuráveis: gravar, zoom contínuo ou foco contínuo.
- Segurar o dedo na tela abre um menu para ligar ou desligar a câmera, travar o foco, apagar a tela e ajustar a
  espera automática.
- Trava de toque e monitor desligado para sessões longas.
- Diagnóstico: "Copiar diagnóstico" no menu de segurar, no painel e no menu da bandeja do Windows junta num texto o
  aparelho, a versão, o que a câmera oferece, os ajustes e as últimas ocorrências. É o que enviar quando algo não
  funcionar no seu telefone. O texto não leva código de pareamento, chaves nem nomes de arquivos.
- Português (padrão) e inglês. Troca-se pelo botão PT-BR / EN no topo do painel ou pelo menu de segurar no
  telefone, e a escolha fica guardada. O aplicativo do Windows tem a mesma opção no menu da bandeja.
- Espera automática: sem ninguém vendo a imagem, gravando ou mexendo por um tempo (10 minutos por padrão), a câmera
  se desliga para poupar bateria e volta sozinha. Uma fonte do OBS fora de cena conta como "ninguém vendo".

### No OBS
- Vídeo sem buffer em nenhuma etapa, com medição de latência ao vivo.
- Dock com todos os controles, a prévia do vídeo transmitido ou o espelho clicável da tela do telefone.
- Padrão de teste: um quadriculado no lugar da imagem da câmera (na tela, na transmissão e na gravação), para
  montar a cena sem expor o que a câmera vê. Liga-se no painel e desliga sozinho ao reabrir o app.
- Com a câmera desligada ou o telefone ausente, a fonte mostra uma animação de espera (`?wait=0` no endereço volta
  ao fundo transparente).

### Com o Afinc Cam para Windows
- Câmera **Afinc Cam** em qualquer programa, em 1280×720 e 1920×1080 a 30 fps. Dois formatos em pé (576×1024 e
  1152×2048) podem ser ligados no menu da bandeja.
- Painel de controle em janela própria, com temperatura e bateria do telefone, e botões para ligar e desligar a
  câmera e a tela do aparelho.
- Tally: o telefone mostra "NO AR" quando a câmera está na saída de programa do OBS.
- Preset por cena: ao trocar de cena no OBS, o preset com o mesmo nome da cena é aplicado.
- Atalhos de teclado que valem em qualquer programa: Ctrl+Alt+Shift+R grava, +C liga/desliga a câmera, +L troca a
  lente, +F tira foto, +1 a +4 aplicam os quatro primeiros presets. Trocam-se em
  `%LOCALAPPDATA%\AfincCam\config.json`.
- A fonte do OBS acompanha o tamanho da transmissão (em pé ou deitado).
- Som do telefone no Windows: toca o microfone do telefone numa saída de som à sua escolha. Apontado para um cabo
  de áudio virtual (por exemplo o VB-CABLE), a outra ponta vira microfone em outros programas.
- O ícone da bandeja mostra o formato em uso e quantos quadros por segundo a câmera está entregando.

### Automação
Comandos por endereço, para botões externos (Stream Deck e semelhantes):

```
http://127.0.0.1:8080/do?t=rec_toggle
http://127.0.0.1:8080/do?t=cam_toggle
http://127.0.0.1:8080/do?t=lens_next
http://127.0.0.1:8080/do?t=photo
http://127.0.0.1:8080/do?t=preset_index&n=1
http://127.0.0.1:8080/do?t=preset_load&name=Entrevista
http://127.0.0.1:8080/do?t=set&k=zoom&v=2
```

## Rede (opcional)

Por padrão só o cabo USB conecta, e o telefone não responde na rede. Para usar por Wi-Fi, com o Afinc Cam para
Windows:

1. No telefone: **CONEXÃO → WI-FI DESLIGADO** (passa a "WI-FI LIGADO").
2. No Windows: marque **Conectar também por Wi-Fi** no menu da bandeja.
3. Com os dois na mesma rede, o aplicativo acha o telefone e pede, uma vez, o código de 6 dígitos que ele mostra.

Pela rede, só entra quem foi pareado, e a conversa com o aplicativo do Windows é cifrada. Os detalhes e os limites
dessa proteção estão em [SECURITY.md](SECURITY.md). Em resumo: use em redes suas.

## Latência

Medida em um POCO F4 (Snapdragon 870) ligado por USB, a 30 fps:

| Etapa | Tempo |
|---|---|
| sensor → GPU do telefone (pipeline da câmera) | ~75 ms |
| codificar | ~10 ms |
| USB até o PC | ~8 ms |
| decodificar no OBS | ~6 ms |
| pintar | ~15 ms |
| **total até a pintura** | **~105–130 ms** em 720p, ~140 ms em 1080p |

Esses números são com o computador folgado. Num notebook carregado (vídeo integrado e processador acima de 70%),
o total medido ficou entre 135 e 180 ms em 1080p. O último trecho é a estimativa do próprio navegador, não uma
medição câmera-a-tela, e a prévia do OBS soma o atraso dela. A maior parte do tempo é gasta dentro do telefone.

Para medir no seu equipamento: `node tools/cam.mjs watch 10`.

## Limitações conhecidas

**Aparelho**
- Testado em **um** aparelho (POCO F4, Android 14). A descoberta de lentes e os controles manuais dependem do que
  cada fabricante expõe; relatos de outros modelos são bem-vindos.
- 10 bits/HDR e 120 fps não entram no POCO F4: a câmera dele não oferece perfis de faixa dinâmica, e os 120 fps só
  existem num modo que não aceita os controles manuais.
- O balanço de branco em Kelvin depende da calibração de cor que o sensor publica; sem ela, o app usa um ajuste
  relativo (mais frio/mais quente).
- Ainda não verificados: flash, foco pelo rosto com um rosto de frente para a câmera, e sessões longas
  (aquecimento).

**Gravação**
- A pré-gravação só vale quando a gravação é o mesmo vídeo da transmissão e não traz som no trecho anterior ao
  toque. O timelapse grava sem som.
- A foto sai no tamanho do vídeo (1080p, ou 4K com a gravação em 4K), não na resolução total do sensor.

**Transmissão e OBS**
- Bitrate alto aumenta a latência quando o OBS decodifica por software: num teste em 720p, 27 Mb/s levou a ~470 ms
  com descartes, contra ~160 ms a 6–12 Mb/s. Para uso ao vivo, fique em 6–12 Mb/s.
- Se o OBS desligar a aceleração do navegador para a sua placa de vídeo, a decodificação fica no processador, e
  1080p pode pesar.
- O áudio no OBS depende de a fonte de Navegador estar com **Controlar áudio via OBS** marcado; sem isso ele sai no
  alto-falante do computador.
- Em transmissão ao vivo, ponha a espera automática em "Nunca": se a câmera dormir com a cena fora do ar, a
  animação de espera aparece por 1 a 2 segundos ao cortar para ela.
- A fonte do OBS e o painel só funcionam pelo endereço local (`http://127.0.0.1:8080`): o navegador só libera o
  decodificador de vídeo nesse endereço. Por isso o Wi-Fi depende do aplicativo do Windows, que traz o telefone
  para o endereço local.

**Afinc Cam para Windows**
- Só Windows 11. A câmera é só vídeo, a 30 fps.
- O Afinc Cam não instala um microfone próprio: o Windows só aceita driver de áudio assinado pela Microsoft. O som
  do telefone depende de um cabo de áudio virtual para virar microfone.
- Os formatos em pé têm larguras fora do comum de propósito: em 720 e 1080 de largura a imagem sai torta nos
  programas que leem a câmera por DirectShow, como o OBS.
- Os primeiros instantes depois de abrir a câmera (cerca de um quarto de segundo) saem pretos.
- Ao acender a tela pelo computador, o telefone volta na tela de bloqueio (em Xiaomi, a permissão "Mostrar na tela
  de bloqueio" do app evita isso).
- O instalador do Windows ainda não é assinado. O APK é assinado com a chave do projeto desde a 1.6.1; quem tem uma
  versão até a 1.6.0 precisa desinstalar o app do telefone uma vez para instalar a nova (os presets e o pareamento
  se perdem; as gravações e as fotos ficam).

## Para quem desenvolve

```
protocol.json             portas, tipos de mensagem e nomes de comando (a referência de todos os lados)
app/                      app Android (Kotlin, Camera2, OpenGL, MediaCodec)
  src/main/assets/        páginas servidas pelo telefone: receptor do OBS, painel e pareamento
windows/AfincCam.App/     aplicativo do Windows (painel, decodificador, ligação com o telefone e com o OBS)
windows/AfincCam.Source/  driver da câmera "Afinc Cam" (Media Foundation)
windows/instalador/       script do instalador (Inno Setup)
tools/                    scripts de build e de uso sem o aplicativo do Windows
```

### Compilar o app Android

Requisitos: JDK 17 e Android SDK 34. No Windows, `tools\setup-toolchain.ps1` instala os dois sem Android Studio.

```
./gradlew assembleDebug          # gera app/build/outputs/apk/debug/app-debug.apk
tools\build.ps1                  # Windows: só compila
tools\build-deploy.ps1           # Windows: compila, instala por USB e abre o app
```

Em aparelhos Xiaomi/HyperOS a instalação por USB só funciona com a tela desbloqueada e a opção **Instalar via USB**
ligada nas opções do desenvolvedor.

### Compilar o Afinc Cam para Windows

Requisitos: .NET 10 SDK, Inno Setup 6, o `adb` (Android platform-tools) e o APK já compilado.

```
windows\montar-instalador.cmd -Versao 1.6.1     # gera windows\dist\AfincCam-Setup.exe
```

O driver roda dentro do serviço de câmeras do Windows e precisa ser registrado como administrador; por isso o
caminho normal de teste é instalar o Setup gerado.

### Testes

```
tools\test.ps1                   # roda tudo: os testes do app (Gradle) e os das páginas e do protocolo (Node)
```

Cobrem a lógica que não depende do telefone: tradução, conferência de origem dos pedidos, comandos por endereço,
cifra do canal da rede, redução de imagem da câmera do Windows e o protocolo. As portas, os tipos de mensagem e os
nomes de comando ficam em [protocol.json](protocol.json); um teste confere que o telefone, o aplicativo do Windows,
as páginas e os scripts batem com ele. Câmera, codificação e interface continuam testadas à mão.

### Ferramentas (`tools/`)

| Arquivo | Para quê |
|---|---|
| `build.ps1`, `build-deploy.ps1`, `setup-toolchain.ps1` | build e ambiente no Windows |
| `test.ps1`, `test/` | testes automatizados |
| `cam.mjs` | `state`, `watch [s]`, `set <chave> <valor>` pela linha de comando |
| `cam-helper.mjs` | para quem usa só o OBS: mantém túnel USB, app e fonte do OBS de pé |
| `obs-setup.mjs` | cria a fonte no OBS; `--substituir "Nome"` entra no lugar de outra fonte |
| `dev-serve.mjs` | serve as páginas localmente para editar sem recompilar |

Variáveis de ambiente dos scripts: `AFINCCAM_SOURCE` (nome da fonte no OBS), `AFINCCAM_OBS`, `AFINCCAM_PORT`.

O que ficou para depois está em [BACKLOG.md](BACKLOG.md).

## Licença

[MIT](LICENSE).

Componentes de terceiros:

| Componente | Onde entra | Licença |
|---|---|---|
| [VCamNetSample](https://github.com/smourier/VCamNetSample), de Simon Mourier | base do driver da câmera do Windows | MIT ([cópia](windows/THIRD-PARTY-VCamNetSample-LICENSE.txt)) |
| [DirectN](https://github.com/smourier/DirectN) (DirectNCore) | driver e aplicativo do Windows | MIT |
| [NAudio](https://github.com/naudio/NAudio) | som do telefone no Windows | MIT |
| [Microsoft WebView2](https://developer.microsoft.com/microsoft-edge/webview2/) | painel e decodificador no Windows | termos da Microsoft para o WebView2 SDK |
| Google ML Kit (Selfie Segmentation) | desfoque de fundo no telefone | termos do ML Kit (não é código aberto) |

O instalador do Windows leva também o `adb` (Android platform-tools), que não faz parte deste repositório e segue
os termos do Android SDK.

Para relatar uma falha de segurança, veja [SECURITY.md](SECURITY.md).
