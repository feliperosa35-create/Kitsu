# Kitsu 1.8.1 — Controles durante a gravação

**Candidata para testes físicos.** Base: código do lançamento 1.8.0, commit `872d1f5`. Versão de produção 1.8.1 / versionCode 101, mesmo applicationId `io.github.feliperosa35_create.kitsu`. Android 10+ (minSdk 29), targetSdk 36. O APK de teste tem ID independente `io.github.feliperosa35_create.kitsu.recordinglab`, nome de launcher Kitsu Test e assinatura de depuração. Pode coexistir com a instalação oficial. O APK de teste original apresentou mensagem de pacote inválido no aparelho; o motivo exato não foi confirmado. A variante Preview 2 descrita abaixo é destinada a pré-lançamento, não à distribuição estável.

## Alterações de interface

- A barra flutuante de REC mostra troca frontal/traseira pelo ícone de inversão. Mesmo em visão limpa o botão de troca continua visível. Nas configurações incompatíveis fica esmaecido e apresenta o motivo ao tocar.
- A opção **Virar gravando**, em Guias, vem ligada por padrão quando não há uma escolha anterior; uma escolha explícita desligada é respeitada. Isso prepara o fluxo GPU/MediaCodec antes de iniciar o REC. Pode ser desligada antes de gravar para reduzir a carga de GPU.
- ISO e shutter: de 68 × 52 dp para área visual de 48 × 37 dp (-29,4% em largura e -28,8% em altura); área de toque de 48 × 48 dp. O botão REC central permanece do mesmo tamanho. Fundo escuro selecionado sinaliza exposição manual.
- Tocar em ISO ou shutter durante o REC ativa a exposição manual, abre a régua correspondente e permite o ajuste durante o take. O painel tem botão **AUTO** para retornar ao AE. Se o ajuste de shutter por ângulo já estiver ativo, tocar em SHUTTER passa para ajuste direto por tempo, sinalizando a mudança.
- Saiu apenas o atalho flutuante de foco A/B durante REC. A ferramenta A/B anterior à gravação permanece no painel de foco. O novo botão de foco ativa/desativa MF; quando ligado, o slider fica imediatamente acima do REC. A faixa vai de infinito à distância mínima suportada pela lente. Ao desligar volta ao AF contínuo (quando oferecido).
- PT/EN: recursos dos controles, acessibilidade, mensagens de disponibilidade e textos de ajuda localizados.

## Implementação

`RecordingControls.kt` reúne a transição manual/automático e a UI de foco. `RecordingControlSample` mantém ISO, tempo de exposição e posição de foco do último resultado válido da sessão de gravação, evitando reutilizar a leitura de uma câmera anterior. Se a primeira medição ainda não chegou, o app solicita aguardar em vez de engatar valores arbitrários.

Os controles reutilizam `swManual`, `swManualFocus`, `sbIso`, `sbShutter` e `sbFocus`. As mudanças de valores e de modo geram solicitações repetidas para os mesmos alvos Camera2 (`setRepeatingRequest`, `TEMPLATE_RECORD` quando aplicável). A mudança AE→M agrupa os parâmetros em uma única atualização em vez de emitir estados intermediários. Não muda resolução, FPS escolhido, codec, arquivo, alvos do encoder nem encerra a gravação por causa do slider. O fluxo de gravação existente e as bibliotecas Rust foram preservados.

A exposição manual é iniciada pela última leitura automática, com a compensação EV previamente incorporada. O multiplicador EV manual é neutralizado para evitar duplicação; o botão AUTO recupera a compensação anterior quando a entrada em manual aconteceu durante o take. A exposição pode variar um pouco se o valor automático estiver fora da faixa manual do aplicativo ou do sensor. O modo Pós mantém os bloqueios originais.

### Mapeamento dos controles

Com N=1000 e p∈[0,N], o ISO existente é calculado em escala logarítmica:

    ISO(p) = ISO_min × (ISO_max / ISO_min)^(p/N)
    p = round(N × ln(ISO_medido/ISO_min) / ln(ISO_max/ISO_min))

O denominador do obturador usa o intervalo de régua existente de 24 a 1000; o tempo solicitado é limitado pela faixa da câmera e pela duração do quadro.

    d(p) = 24 × (1000/24)^(p/N)
    t = 10^9 / max(d(p), FPS_sensor) ns

A escala de foco é linear em dioptrias (0 = infinito). O hardware pode apresentar posições discretas ou distâncias aproximadas, conforme calibração.

    D(p) = D_max × p/N
    distância aproximada = 1 / D metros, para D > 0

A função `refreshLensManualControls` recalcula a disponibilidade e limites ao abrir ou trocar de câmera, sem usar faixas da lente anterior. Em uma lente de foco fixo, o controle manual de foco não é oferecido. Em câmera limitada, sem faixas de ISO/tempo ou sem controle AE manual, não se simula suporte. Na troca frontal/traseira, AE e AF retornam aos padrões automáticos da câmera nova; o usuário poderá reativar o manual se houver suporte.

### Troca frontal/traseira

`FlipRecording.kt` mantém a implementação original que preserva o gravador ligado à GPU e altera apenas a câmera que o alimenta. A troca depende de configuração SDR compatível, ausência de Steady, K-Log e Perfil Pós, encoders/superfícies e relógios de timestamp compatíveis e orientações compatíveis. Pode haver uma breve pausa de imagem enquanto a câmera reabre; não se promete transição sem quadros perdidos. Caso a outra câmera recuse a sessão, o app usa o tratamento de falha existente para finalizar o trecho válido. Durante abertura, troca e salvamento os ajustes aguardam a sessão ficar pronta. Os usuários que priorizam gravação direta em aparelhos modestos podem desligar Virar gravando antes do REC.

## Verificação nesta revisão

- 14 testes JUnit executados na JVM: quatro de mapeamento de ISO, shutter e foco; sete de política de atualização (incluindo 100→101 com o mesmo certificado e isolamento do pacote de teste); três de localização. Todos passaram.
- XML verificado: áreas de toque de 48 dp, painel de foco imediatamente antes de shutterRow, remoção do atalho flutuante A/B e recursos PT/EN válidos.
- Gradle: assembleDebug (recordingLab) e assembleRelease (signExternally); Rust preexistente, inalterado. APKs conferidos com aapt2, zipalign e apksigner; o de produção foi deliberadamente gerado sem assinatura.
- Não há aparelho Android conectado a este ambiente. Testes Camera2/MediaCodec físicos e de layout em tela real continuam pendentes. A aceitação do pedido por Camera2 não garante que todos os drivers cumpram o valor solicitado.

## Teste recomendado no seu POCO C65

1. Instale Kitsu Test sem desinstalar o Kitsu oficial.
2. Selecione vídeo SDR/H.264 em 1080p/24 ou 30 fps, sem Steady, K-Log ou Perfil Pós. Grave 10–20 segundos. Confirme se o botão de trocar câmera está visível.
3. Com AE inicial, toque ISO, mova o slider e verifique a luminosidade. Abra SHUTTER, varie o tempo, depois toque AUTO. Verifique movimentos e luminosidade.
4. Ative foco durante a gravação; deslize de infinito a perto e confirme a mudança real de foco. Desative e confira o AF.
5. Troque para a frontal e volte à traseira durante o mesmo take; verifique se a gravação e o áudio continuam e se a duração final faz sentido. Teste o foco fixo na frontal se for o caso.
6. Pare e abra o vídeo na galeria. Verifique áudio, movimento, duração, orientação, exposição e foco. Repita em inglês, 720p e em um perfil incompatível (o ícone deve continuar visível mas informar a restrição).
7. Compare fluidez/aquecimento com a opção Virar gravando desligada antes do REC.

## Próxima publicação

Depois de validar o teste, assine o APK de produção com **a mesma chave da versão 1.8.0**. Não gere uma nova keystore. Utilize o script existente, na pasta do kit ou do projeto, e coloque o APK de produção não assinado nessa pasta:

```powershell
.\tools\release\Sign-Kitsu.ps1 -UnsignedApk .\Kitsu_1.8.1_Producao_Nao_Assinado.apk -OutputDir "$env:USERPROFILE\Kitsu-Releases\1.8.1"
```

A subpasta evita sobrescrever os metadados da 1.8.0. O certificado esperado (SHA-256 público) é:
`f1c95bedbea23693ba017247ae43a55a5bb2a96e38a6e9c2446c64d088694c38`.

Teste a instalação sobre a 1.8.0 oficial, depois publique somente o APK assinado e o JSON gerado na mesma execução em `v1.8.1`. A publicação deve ser feita somente quando aprovada: a versão 1.8.0 poderá então detectar a atualização. O pacote de teste independente não pertence ao canal estável. Nunca envie o JKS/senha ao GitHub.

## SHA-256 dos APKs entregues

- `Kitsu_1.8.1_Teste.apk`: `41332417c67f67824b09009e3132450c34a0661751994656200f795868671646`
- `Kitsu_1.8.1_Producao_Nao_Assinado.apk`: `344edc7caf89872ecfd3855d61c51149a884208ec577a8dc294f85454fbd655d`


## Preview 2 — nova tentativa de instalação

- Gradle: `-Prust=false -PrecordingPreview -PsignExternally=true :app:assembleRelease`; compilação release otimizada e não depurável, concluída com sucesso.
- Nome **Kitsu Preview**; identificador novo `io.github.feliperosa35_create.kitsu.recordingpreview`; versionCode 101 / versionName 1.8.1-preview.2.
- Assinatura com chave dedicada a testes, sem acesso à chave original de produção. Assinaturas v1, v2 e v3 verificadas separadamente com apksigner; v3 verificada no intervalo SDK 29–36.
- Integridade ZIP/CRC, alinhamento 16 KiB e as quatro bibliotecas nativas idênticas às da 1.8.0 conferidos. APK SHA-256 `8b910ebf29b7968be947a4f7ff53365c4a0e29bbef2a847219a1bae8607ebafc`.
- Instalação física permanece pendente. Não substituir a 1.8.0, não desinstalar a versão oficial. Não há garantia de que a alteração resolva o erro genérico sem o código de falha do instalador.
- O código atualizado é distribuído no ZIP de projeto anexado ao pré-lançamento; as fontes automáticas do GitHub relativas à tag da base não contêm esta revisão se a branch ainda não foi atualizada. O canal estável e seu JSON permanecem inalterados.
