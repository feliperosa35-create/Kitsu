# Kitsu 1.8.1 — organização da interface e candidata de produção

## Alterações

- **Grades:** somente composição. Removidos os atalhos rápidos 20/100 Mbps, seletor de qualidade do LUT, Painel, espelhamento e opção de troca de câmera durante REC.
- **Ferramentas:** novo cartão com os modos de espelhamento selfie (Padrão, Espelhada, Real) e a opção Virar gravando (mostrada em vídeo, alterável fora de REC); o cartão existente Painel ao vivo foi transferido da aba Vídeo, com seus mesmos IDs, três modos e relatório da última gravação.
- **Analógico → Qualidade LUT:** dois cartões Leve/Qualidade. Mantida a preferência `lut_live.fast`; não modifica o efeito, lente, filme ou a seleção de LUT. A alternativa Leve continua privilegiando fluidez; Qualidade exige mais da GPU. Não se introduziu novo algoritmo de LUT.
- O controle completo de bitrate em Vídeo foi preservado: interpretou-se a retirada como referente aos atalhos das grades.
- Rótulos, dicas de ajuda e avisos de troca de câmera atualizados em PT/EN. Preferências de espelhamento e troca de câmera permanecem no mesmo armazenamento. Os ajustes são impedidos com os controles travados ou durante a gravação.

## Motor de imagem

Base: motor original da pré-release 1.8.1-test.4. Nenhuma alteração nesta reorganização às fórmulas dos shaders, bibliotecas Rust ou NEON, ou lógica do codificador. Permanecem as seis otimizações documentadas em `Kitsu_Tecnico.md`:
limite de resolução exclusivo do visor com efeito ativo, ADAPT assíncrono, monitoramento assíncrono, preparação de shaders fora de REC, tamanho do visor fixo por take e cache de miniaturas. O arquivo continua com as dimensões/configurações solicitadas, sujeitas à capacidade real de sustentar os quadros em tempo real. O visor pode ficar menos nítido. Os quatro binários libfoxycore.so foram comparados byte a byte com o da variante anterior e continuam idênticos.

## Atualização de produção

| Campo | 1.8.0 estável | 1.8.1 candidata |
|---|---|---|
| versionCode | 100 | 105 |
| versionName | 1.8.0 | 1.8.1 |
| ID | io.github.feliperosa35_create.kitsu | io.github.feliperosa35_create.kitsu |
| Assinatura | Certificado de produção verificado | Pendente de assinatura local com a mesma chave |
| Android mínimo | API 29 | API 29 |

A versão interna 105 supera tanto o código 100 estável quanto o 104 do teste isolado. A pré-release .analoglab tem outro pacote e não é alvo da atualização estável. A impressão SHA-256 do certificado oficial, extraída do próprio APK estável anterior, é `f1c95bedbea23693ba017247ae43a55a5bb2a96e38a6e9c2446c64d088694c38`.

O script Windows local verifica o pacote e a versão antes de assinar, valida alinhamento, assinatura e certificado exato depois de assinar e somente então exporta `Kitsu.apk` e `kitsu-update-stable.json`. A chave e as senhas não fazem parte dos arquivos entregues. Não se cria uma nova chave para este release. O manifesto deve acompanhar exatamente o APK assinado; o verificador do Kitsu confere a correspondência do SHA-256 com o digest do ativo informado pelo GitHub.

## Validação realizada

- Gradle `-Prust=false -PsignExternally=true --offline :app:assembleRelease`: sucesso, incluindo R8 e tarefas de lint vital.
- Inspeção aapt: pacote oficial, rótulo Kitsu, versionCode 105, versionName 1.8.1, Android 10+, alvo API 36, quatro ABIs.
- zipalign verificado com alinhamento nativo de 16 KiB; ZIP interno íntegro. APK entregue **sem assinatura** por design.
- Teste estático `tools/settings/check_organization.py`: aprovado, incluindo unicidade dos IDs, localização dos controles, composição exclusiva no painel de grades e catálogo de traduções.
- 18 testes JVM passaram (4 matemática de REC, 4 política de fluxo, 7 atualização incluindo 100→105, 3 tradução).
- 3 testes Robolectric não chegaram às asserções de UI: o Android instrumentado de API 35 não estava em cache e a obtenção da dependência falhou por DNS. Não considerar esses testes aprovados.
- Não houve instalação no POCO C65 nem teste real de atualização, câmera, driver GPU ou codificador nesta etapa. A compatibilidade de instalação final depende da assinatura correta e do teste sobre 1.8.0.
- O script PowerShell foi preparado para execução local no Windows; não foi executado com a chave privada nesta máquina.

## Roteiro de aceite

1. Usar o kit de assinatura no Windows, com a chave original, e conferir os dois arquivos de saída.
2. Instalar a produção 1.8.1 por cima de 1.8.0, sem desinstalá-la. Confirmar o diálogo de atualização, abrir o app e verificar preferências locais.
3. Conferir Grades, Ferramentas, Analógico → Qualidade LUT, ajuste de bitrate em Vídeo e PT/EN. Testar espelhamento frontal e Virar gravando nos modos compatíveis, painel desligado/breve/completo e o arquivo salvo.
4. Testar 720p e 1080p 30 FPS, 30 Mbps H.264, com e sem efeitos e ADAPT. Verificar a fluidez e se os arquivos têm áudio, duração e resolução corretos.
5. Enviar somente os arquivos assinados; conferir assinatura e SHA antes de publicar como estável `v1.8.1` (Kitsu) e marcar Latest. Verificar o aviso de atualização no app 1.8.0.

**Estado: pacote compilado; publicação estável pendente da assinatura definitiva.**
