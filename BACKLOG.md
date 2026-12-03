# Backlog do Afinc Cam

Versão fechada: **1.4.2** (03/12/2026). O que está aqui ficou para depois; nada disto está em andamento.

## Antes de tornar o repositório público

Revisão feita em 03/12/2026. Corrigido na 1.4.2: o endereço local recusava nada (qualquer site aberto no navegador
alcançava a câmera); README, créditos de terceiros e SECURITY.md. Falta decidir:

- **E-mail pessoal nos commits.** Todo o histórico leva o e-mail pessoal do autor. Trocar exige reescrever os
  commits e as tags (push forçado).
- **Releases antigas.** A 1.0.x aceitava qualquer um na rede sem código; a 1.4.0 tem a webcam lenta; todas até a
  1.4.1 têm a falha do endereço local. Apagar as antigas ou publicar só a partir da 1.4.2.
- **`adb` dentro do instalador.** Os termos do Android SDK restringem redistribuir esses binários. Alternativas:
  baixar na instalação ou pedir que o usuário instale.
- **Chave de assinatura do APK.** As releases usam a chave de depuração desta máquina; um APK compilado em outra
  não atualiza por cima. Criar uma chave própria, guardada fora do repositório.
- **Relato privado de falhas** no GitHub: ligar em Settings → Security (o SECURITY.md aponta para ele).
- README só em português e sem imagens; sem testes nem build automático.

## Conferências pendentes

Recursos entregues, mas ainda não vistos funcionando de ponta a ponta:

- **Foco pelo rosto:** o modo liga, mas no teste não havia um rosto de frente para a câmera. Falta ver a caixa aparecer e o foco acompanhar.
- **Branco pelo cartão** com um cartão cinza ou branco de verdade (em cena escura, o matiz saturou).
- **Sincronismo entre boca e som** no OBS.
- **Limitador de áudio** com som alto.
- **Atalhos de teclado** apertados no teclado (o teste entregou o evento direto ao aplicativo).
- **Pareamento do zero pelo canal cifrado** (o teste usou um computador já pareado).
- **Câmera do Windows dentro dos programas** (Câmera do Windows, Teams, Meet): os 30 quadros por segundo da 1.4.1 foram medidos por DirectShow.
- **Wi-Fi no aplicativo do Windows** depois de a rede virar opcional, e a coluna de temperatura/bateria vista no painel.
- **Formatos em pé dentro do OBS** (576×1024 e 1152×2048 foram conferidos pelo DirectShow, não numa fonte do OBS).
- **Giro físico do telefone** com o OBS acompanhando.
- **Estabilização:** o efeito na imagem.
- **Seletor de arquivo `.cube`** pelo telefone.
- **Sessão longa só por Wi-Fi**, sem cabo.
- **Prévia do vídeo no painel na RTX 3060** (neste notebook a decodificação é por software).

## Recursos

Em ordem de prioridade se a ideia for distribuir; para uso próprio, 4 e 6 rendem mais.

1. **Testar em outros aparelhos Android** e tratar as diferenças (lentes ocultas, limites de ISO, formatos). Hoje só o POCO F4 foi testado.
2. **Assinatura de código.** Um certificado EV em nome da empresa resolve duas coisas:
   - o aviso do SmartScreen no instalador;
   - o **"Microfone Afinc Cam" dedicado** (driver de áudio próprio; o Windows só carrega driver de áudio assinado pela Microsoft, via Partner Center). Hoje o som do telefone depende de um cabo de áudio virtual.
3. **Atualização automática:** o aplicativo do Windows avisa que há versão nova e atualiza o telefone pelo cabo.
4. **Enquadramento automático:** recorte que segue o rosto dentro do 4K do sensor.
5. **Saída SRT ou NDI**, para outro computador, pela internet, ou para programas que não o OBS.
6. **Várias câmeras:** dois ou mais telefones ao mesmo tempo, cada um como uma fonte e uma câmera do Windows.
7. **Fundo removido ou trocado no PC** (hoje só há desfoque no telefone).

## Adiados antes

- **iPhone** (precisa de um Mac para compilar).
- **Play Store** e assinatura do APK.
- **Áudio estéreo** e monitor por fone.
- **Desaperto anamórfico** e **proxy salvo** junto da gravação.
- **Workflow de build no GitHub** (`.github/workflows/build.yml` está fora do repositório: o token usado não tem o escopo `workflow`).

## Não cabe no POCO F4

- **10 bits/HDR:** a câmera não oferece perfis de faixa dinâmica.
- **120 fps:** só existe num modo de alta velocidade que não aceita os controles manuais.

## Limites conhecidos, por decisão

- **Espera automática em transmissão ao vivo:** se a câmera dormir com a cena fora do ar, a animação aparece por 1–2 s ao cortar para ela. Quem transmite ao vivo põe em "Nunca". Uma saída seria acordar a câmera quando a cena entra em pré-visualização.
- **Formatos em pé com larguras fora do comum:** em 720 e 1080 de largura a imagem sai torta por DirectShow.
- **Pré-gravação** só com a gravação em "= OBS", e sem som no trecho anterior ao toque.
- **Foto** no tamanho do vídeo, não na resolução total do sensor.
- **Código do pareamento** protegido contra quem escuta a rede, não contra alguém no meio da conexão naquele instante.
