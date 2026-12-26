# Kitsu — assinatura definitiva e atualizações no GitHub

## 1. Antes de distribuir

O pacote de produção permanece `io.github.feliperosa35_create.kitsu`. O APK experimental de atualizações fica separado em `io.github.feliperosa35_create.kitsu.paperlab.filme.updater`, assinado com a chave de depuração desta etapa. Ele pode coexistir com o Fix 1 (`io.github.feliperosa35_create.kitsu.paperlab.filme`); não se trata de uma atualização direta do Fix 1, pois a chave antiga de teste não está disponível neste ambiente. A versão 1.8.0 de produção utiliza versionCode 100 (teste: 9).

Android só aceita atualização quando o pacote e a assinatura são compatíveis e o código da versão não diminui. A primeira instalação estável pode conviver com a variante de teste. Não apague a variante de teste nem suas mídias sem necessidade. Se já distribuiu um APK com o mesmo pacote de produção e outra assinatura, confirme a estratégia de migração.

## 2. Criar a chave de produção no seu PC Windows

Instale Android Studio, JDK e Android SDK 36, Build Tools 35.0.0. Abra PowerShell na raiz do projeto e execute:

```powershell
.\tools\release\Sign-Kitsu.ps1 -CreateKey
```

O keytool solicitará que você escolha uma senha. A chave JKS será criada em `%USERPROFILE%\Kitsu-Private\kitsu-release.jks` (alias `kitsu`). Use uma senha única, forte, e guarde-a junto de backups seguros da chave. O script recusa sobrescrever uma chave existente. Nunca compartilhe a chave ou as senhas no GitHub, chat, logs ou integrações. Teste a recuperação de uma cópia em local privado.

Se a política do PowerShell bloquear o script, não desative a segurança global: abra o script e leia seu conteúdo, depois execute localmente com as permissões aprovadas por você. Também é possível criar a chave via Build → Generate Signed Bundle / APK no Android Studio e apontar o caminho e alias pelo parâmetro `-KeyStore` e `-Alias`.

## 3. Gerar o APK de produção assinado

Na raiz, com a chave criada:

```powershell
.\tools\release\Sign-Kitsu.ps1
```

Para usar um APK de produção não assinado já compilado desta mesma versão, execute alternativamente `.\tools\release\Sign-Kitsu.ps1 -UnsignedApk "C:\Downloads\Kitsu_1.8.0_Producao_Nao_Assinado.apk"`. Confira origem e SHA-256 antes.

Sem esse parâmetro, o script compila `assembleRelease` com os binários Rust incluídos, alinha o APK, solicita privadamente a senha ao apksigner, verifica a assinatura/alinhamento e gera, na pasta `%USERPROFILE%\Kitsu-Releases`:

- `Kitsu-1.8.0.apk`: pacote definitivo de produção, assinado com sua chave.
- `kitsu-update-stable.json`: código de versão, pacote, nome do APK, SHA-256 do arquivo e SHA-256 do certificado público.

O JSON não contém senhas ou chave privada. Não sobrescreva arquivos antigos: mova a saída anterior para outra pasta. Se desejar usar a keystore de outro local: `-KeyStore "D:\Kitsu-Private\kitsu-release.jks"`. Se alterar código Rust, recompile as quatro ABIs antes de assinar.

Para Android Studio/Gradle em alternativa, o projeto aceita `keystore.properties` local (ignorado no Git, **não versionar**); o script acima evita gravar senhas em texto plano. Nunca utilize a chave Debug para uma distribuição estável.

## 4. Testar e publicar a release estável

Instale o APK assinado no POCO C65 e em outros aparelhos. Verifique foto/vídeo, salvar mídia, alternar PT/EN e Opções → Versão. Os testes em JVM/host não substituem hardware. Só após esses testes, crie uma release **não pré-release**, tag `v1.8.0`, no repositório público Kitsu. Anexe o **APK assinado** e o **kitsu-update-stable.json** gerado junto com ele. Não anexe o JKS, senhas ou propriedades de assinatura. O GitHub precisa reportar o digest SHA-256 do ativo.

Cada atualização futura deve ter `versionCode` maior, mesmo ID de pacote e mesma assinatura de produção. Modifique os números em `app/build.gradle.kts` antes de compilar. O manifesto deve ser regenerado a partir do APK efetivo, nunca editado manualmente para simular outra versão.

### Canal experimental

Compile com `./gradlew -Prust=false -PpaperLab -PfilmTest -PupdateLab :app:assembleDebug`, use a mesma assinatura de teste, e gere `kitsu-update-test.json` via `tools/release/generate_update_manifest.py`. Publique uma pré-release. O verificador rejeita APKs de outros pacotes, canais e certificados; não oferece downgrade nem executa instalação automática.

## 5. Privacidade e segurança

O verificador usa HTTPS ao GitHub público e não precisa de tokens. Não envia fotos, vídeos, conta, identificadores ou logs. A consulta automática (uma tentativa por 24 horas quando o visor estiver ocioso) pode ser desativada em Opções → Versão. O download/instalação é iniciado pelo usuário na página oficial e o Android realiza a validação do APK. O Nível de suporte permanece dependente do hardware.

Para Google Play, gerar AAB e avaliar o Play App Signing separadamente. Para manter distribuição por GitHub e Play com atualizações cruzadas, planeje a mesma chave de assinatura de app conforme a documentação Android; uma chave de upload não é necessariamente a chave de assinatura do app.
