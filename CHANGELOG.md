# Changelog / Histórico

## 1.8.3 — Candidate / Candidata (versionCode 107)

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
- GitHub only; source publication approved by maintainer. Production signing and in-place upgrade test pending / Somente GitHub; publicação do código aprovada pelo mantenedor. Assinatura de produção e teste de atualização sobre a estável pendentes.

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
