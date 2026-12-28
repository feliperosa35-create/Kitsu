# Privacy / Privacidade — Kitsu 1.8

## English

Camera and microphone access are used for photography/video and optional audio/voice functions. Files captured by the app and settings are stored locally as described in the README. The user can share selected media via Android's share chooser.

In the Template preview, the Android document picker grants access only to selected images. Two independent local drafts (one preset and one free composition) retain their content URIs, frame geometry and edit parameters. The editor decodes, composes and exports locally; it does not upload media. JPEG exports are stored in the public Pictures/Kitsu Templates folder.

The update checker queries the public GitHub Releases API over HTTPS. Kitsu sends no photos, video, audio, account credentials, device identifiers, capture settings or logs to the update service. GitHub and the network provider receive ordinary request metadata, such as the IP address, when connections are made. The checker locally compares the installed package, version and signing certificate to published update metadata. Automatic checks can be disabled from Options → Update; users can check manually. The app opens the official release page only after the user chooses to do so, and does not silently download or install an APK.

Android's optional downloadable font and speech services may use their own network services and are subject to provider policies. GitHub's privacy statement: https://docs.github.com/en/site-policy/privacy-policies/github-general-privacy-statement.

## Português (Brasil)

O acesso à câmera e microfone atende fotografia/vídeo e funções opcionais de áudio/voz. As mídias capturadas pelo aplicativo e os ajustes são armazenados localmente conforme o README. O usuário pode compartilhar mídias selecionadas pelo seletor Android.

Na prévia Template, o seletor Android concede acesso apenas às imagens escolhidas. Dois rascunhos locais independentes (predefinição e composição livre) guardam suas URIs, geometrias e ajustes. Decodificação, composição e exportação ocorrem no dispositivo, sem envio das mídias. Os JPEGs são salvos em Pictures/Kitsu Templates.

O verificador de atualizações consulta a API pública GitHub Releases por HTTPS. O Kitsu não envia fotos, vídeos, áudio, credenciais de conta, identificadores de aparelho, parâmetros de captura ou logs para o serviço de atualizações. GitHub e provedores de rede recebem metadados comuns de conexão, como o endereço IP. O verificador compara localmente pacote, versão e certificado de assinatura aos metadados de atualização publicados. A verificação automática pode ser desligada em Opções → Versão, e a consulta manual permanece disponível. O aplicativo só abre a página oficial da versão quando solicitado, sem download ou instalação silenciosa de APK.

Serviços opcionais de fontes baixáveis e reconhecimento de fala do Android podem usar rede e seguem as políticas de seus provedores. Política de privacidade do GitHub: https://docs.github.com/en/site-policy/privacy-policies/github-general-privacy-statement.
