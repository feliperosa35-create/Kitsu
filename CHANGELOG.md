# Changelog / Histórico

## 1.8.4 — Stable / Estável (versionCode 108, 2026-12-28)
- Approved Template preview.2 built with the production application ID. / Prévia Template aprovada, compilada com identificador de produção.
- Production signing, 563 original APK entries, update metadata and published asset digests verified; maintainer confirmed successful upgrade from stable 1.8.3. / Assinatura, 563 entradas originais, metadados e hashes dos ativos verificados; mantenedor confirmou atualização da 1.8.3.
- [Official stable release / Release estável oficial](https://github.com/feliperosa35-create/Kitsu/releases/tag/v1.8.4). Source commit / Commit: fcf7c608a4310337b374ddb89669f25482a1f83e.

## 1.8.4 — Template preview.2 / Prévia Template (versionCode 108, unpublished)
- Fifteen photographic presets (grids, sequences, backgrounds, overlays) plus the eight creative layouts. / Quinze predefinições fotográficas (grades, sequências, fundos, sobreposições) e os oito modelos criativos.
- Free layout: one to four continuous 4:5 pages and up to twelve freely positioned frames; arrange first, then fill; separate locally saved drafts. / Modo Livre: uma a quatro páginas contínuas 4:5 e até doze quadros livres; monte primeiro, preencha depois; rascunhos separados.
- Preview without edit guides, geometry and layer controls, and capture return after JPEG save. / Prévia sem guias, controles de geometria e camadas, retorno após salvar JPEG.
- Isolated package for preview.2; stable and previous preview installations are untouched. / Pacote isolado; instalações anteriores preservadas.

## 1.8.4 — Template preview.1 / Prévia Template (versionCode 108, unpublished)
- Eight original layouts, local draft, document picker and Kitsu capture, touch crop, palettes, color tables and seamless JPEG carousel/panorama. / Oito modelos originais, rascunho local, importação e captura Kitsu, recorte ao toque, paletas, tabelas de cor e exportação contínua.
- The former live stylized-effect selector is replaced by Template; previously selected effects reset to neutral. / O seletor antigo de efeitos estilizados dá lugar ao Template; efeitos antigos voltam a neutro.
- Isolated preview package and test signing; production publication requires maintainer validation and signing. / Pacote isolado e assinatura de teste; publicação estável depende da validação e assinatura do mantenedor.

## 1.8.3 — Stable / Estável (versionCode 107, 2026-12-28)

### HDR detail / Detalhes HDR (tested in preview.4)
- Spatial denoise adapts to effective local fusion weight in luminance and chroma. / Redução espacial de ruído conforme o apoio efetivo local na luminância e crominância.
- Bounded quarter-pixel Catmull–Rom bicubic Y sampling, bilinear border fallback; no change to the VU interpolation. / Bicúbica de luminância com proteção antirringing e bordas bilineares.
- Face ROI: 32×32 overlapping alignment patches spaced 16 px, confidence-consistent motion interpolation; coarse 64 px background retained. / Blocos faciais sobrepostos de 32×32, passo 16, fundo de 64.
- HDR requests FAST only for one or two planned frames when supported; longer bursts prefer OFF when selected or MINIMAL otherwise. / FAST apenas para rajadas curtas; nas longas, OFF ou MINIMAL.
- Same bounded direct-buffer capture and thermal limits. / Mantidos os buffers limitados e as proteções térmicas.

### HDR memory / Memória HDR (tested in preview.3)
- Native direct NV21 capture, precomputed alignment proxies, bounded buffer reuse; fusion math unchanged. / Captura NV21 nativa, proxies antecipados, pool limitado; matemática de fusão preservada.
- Moderate heat allows 8 or 6 frames instead of 3; explicit cap diagnostics, with camera, motion and memory fallback. / Calor moderado permite 8 ou 6 quadros; diagnóstico do limite e proteções mantidas.

### Base HDR
- Launcher label / Nome no Android: Kitsu Camera. Internal wordmark / Marca interna: K I T S U.
- Kitsu Selfie: adaptive same-exposure YUV burst, local motion rejection, temporal denoising and guided local tone mapping in Rust (ARM64 NEON patch search).
- Kitsu Selfie: seletor Automático ou 2–12 quadros, refino subpixel, fusão robusta, denoise multiescala e ganho de sombras condicionado ao ruído residual. / Automatic or 2–12 frames, subpixel refinement, robust fusion, multiscale denoising and noise-aware shadow lift.
- HDR adaptativo: compensação temporária para contraluz quando suportada, limites de temperatura e memória, resolução automática original.
- GitHub only; stable release published, production signature and APK contents verified. / Somente GitHub; release estável publicada, assinatura de produção e conteúdo do APK verificados.

## 1.8.2 — GPLv3 and source reproducibility / GPLv3 e reprodutibilidade (versionCode 106)
- Launcher label KITSU CAMERA; KITSU inside the application and package ID unchanged.
- GPL-3.0-only for this revision; prior MIT grant and third-party notices retained.
- Maintainer-confirmed origin, nine LUTs reproduced byte for byte, SR32 weights regenerated from synthetic source and new verification tools.
- Pinned source-only Rust build; F-Droid draft recipe (disabled pending validation) and provenance audit.


## 1.8.1 — Production candidate / Candidata estável (versionCode 105)
- Guides / Grades: composition grids only; remove the quick 20/100 Mb/s bitrate shortcuts. The main Video bitrate slider remains.
- Tools / Ferramentas: selfie mirroring, front/rear switching while recording and the live panel, including its report and three modes.
- Analog / Analógico: LUT quality category with Light/Quality, retaining the existing stored choice.
- Preserve the original analog engine and Rust binaries. Limit only preview resolution with effects, read ADAPT and monitoring samples asynchronously, warm applicable shaders, lock preview size per take and cache analog thumbnails.
- Production APK uses the same package as 1.8.0. The existing production signing certificate is required; stable publication pending verified local signature and upgrade test.

### Earlier 1.8.1 recording-controls candidate (versionCode 101)
- Visible front/rear switch during recording, enabled by default for compatible SDR configurations; the prior Guides toggle and profile restrictions remain.
- Compact ISO/shutter controls with 48 dp touch targets. They can enter manual exposure during recording from the active camera measurement; AUTO restores AE.
- Replace the in-recording A/B shortcut with a manual focus toggle and slider immediately above REC. Keep pre-record A/B tools.
- Refresh per-lens exposure/focus capability ranges on camera swaps. Protect adjustments during recording startup, switching, and finalization.
- Production versionCode 101; isolated recording-test APK for physical testing. No native pipeline changes.

## 1.8.0 — GitHub updates / Atualizações pelo GitHub
- New in-app public release checker, with manual and optional automatic checks.
- Separate testing and stable channels; a newer version must match package ID, signing certificate and GitHub's APK digest.
- New isolated Update Lab APK; it does not replace 1.7 Fix 1 (the earlier test signing key is unavailable in this environment).
- Local Windows production signing script and update metadata generator; production versionCode 100.
- HTTPS only; no silent installation. The camera, image pipelines and native libraries are unchanged in this revision.

## 1.7-pro-en-pt-fix1
- ICU-compatible dynamic translation, Portuguese fallback and independent regression checks.

## 1.7-pro-en-pt
- Bilingual interface, neutral analog names, documentation, dependency/asset inventories and third-party notices.
