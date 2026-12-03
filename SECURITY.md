# Segurança

## Como relatar uma falha

Não abra uma issue pública para falhas de segurança. Use o relato privado do GitHub neste repositório
(aba **Security → Report a vulnerability**). Descreva o que acontece, como reproduzir e a versão do app e do
aplicativo do Windows.

## O que o Afinc Cam expõe

- **Por cabo USB (padrão):** o telefone atende na porta 8080 só para o próprio aparelho; o computador chega até
  ela pelo túnel do `adb`. Quem tem o cabo e a depuração USB autorizada controla a câmera, sem código.
- **No computador:** o endereço `127.0.0.1:8080` atende programas locais e as páginas do próprio Afinc Cam.
  Pedidos vindos de outros sites abertos no navegador são recusados (conferência de origem e do nome do host).
- **Pela rede (opcional, vem desligada):** só entra quem foi pareado com o código de 6 dígitos mostrado no
  telefone. O Afinc Cam para Windows usa um canal cifrado (ECDH P-256 + AES-256-GCM) na porta 8444; a porta 8080
  fica acessível sem cifra para navegadores pareados.

## Limites conhecidos

- O canal cifrado é um protocolo próprio e não passou por auditoria independente.
- O pareamento é protegido contra quem escuta a rede, mas não contra alguém que se ponha no meio da conexão no
  momento em que o código é digitado. Pareie numa rede sua.
- Programas rodando no mesmo computador, com o mesmo usuário, conseguem falar com a câmera pelo endereço local.
- O instalador do Windows e o APK das releases ainda não são assinados com um certificado próprio.
