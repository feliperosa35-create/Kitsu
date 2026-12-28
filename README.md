# Kitsu Camera

[Português (Brasil)](README.pt-BR.md) · [Credits and contributors](CONTRIBUTORS.md) · [Third-party licenses](THIRD_PARTY_NOTICES.md) · [License review (PT-BR)](AUDITORIA_LICENCAS.md) · [Privacy](PRIVACY.md) · [Changelog](CHANGELOG.md)

Kitsu is an Android camera project focused on manual photography, cinematic video, on-device color processing, and computational imaging on a wide range of mobile hardware. It uses Kotlin, Java interoperability, Rust/JNI, Camera2, MediaCodec, and OpenGL ES. Its camera controls and processing paths are selected according to device capabilities rather than promising features that a sensor or encoder cannot provide.

## Version and installation

**Installation:** [Latest published stable release](https://github.com/feliperosa35-create/Kitsu/releases/latest). The [1.8.3 stable release](https://github.com/feliperosa35-create/Kitsu/releases/tag/v1.8.3) (versionCode 107) was published on 28 December 2026. It uses the same package and production certificate as 1.8.2 (106).

**Current stable version:** 1.8.3 (versionCode 107), Android 10+ (API 29), target API 36. Launcher label **Kitsu Camera**, internal wordmark K I T S U; production application ID unchanged. GPL-3.0-only, with prior MIT grants and third-party notices preserved. Distribution remains on GitHub. The maintainer signed and approved publication of this HDR memory and detail revision. The signature, metadata and all 560 APK content entries were verified against the unsigned build; broader device testing remains necessary. The approved Template preview is being prepared as production 1.8.4 (versionCode 108), pending production signing and an in-place upgrade test.

The APK contains arm64-v8a, armeabi-v7a, x86_64 and x86 Rust libraries. The Android installer requires the same signing identity to update an existing package. Back up media before changing installations.

### Template (1.8.4 release candidate)

Analog → Template offers **Presets** and **Free**. Fifteen photographic layouts use clean grids, sequences, border overlays, backgrounds and seamless multi-page compositions; the eight original creative layouts remain available. Free starts with an empty canvas of one to four 4:5 pages. Tap + Frame and a canvas position; drag, resize with the corner or pinch, choose aspect ratio, border, rotation and layer order. Add a full-canvas background photo as a layer. Arrange first, then select Fill photos to capture into the selected frame or import images. The camera returns to the editor after a successful JPEG save when the capture pipeline is idle. The independent preset and free drafts are stored locally. Apply supported film color tables to all photos or individually, preview without edit guides and export JPEGs at 1080 × 1350 or 2160 × 2700 per carousel page, or one continuous panorama. No network or media-wide permission is needed by the editor. Originals are unchanged. The legacy live effect selector is retired. [Technical notes](Kitsu_Template_Tecnico.md).

### Kitsu Selfie

Enable Kitsu Selfie from the K I T S U panel, select the front camera in Photo mode and leave Adaptive HDR on (default). Choose HDR frames: Automatic or 2–12. That is a requested target; motion, camera capabilities, temperature and available memory can shorten it. It combines a same-exposure YUV burst in Rust, aligns at quarter-pixel precision, rejects local motion, filters residual luminance and chroma noise, and limits guided shadow lift according to measured residual noise. It protects highlights with temporary EV compensation when supported; manual controls remain respected. The automatic output size remains the sensor size. Optional screen fill, comparison reference, texture and upscaling controls are retained. Existing RAW mode is available with HDR off when supported. Actual camera throughput and photographic gains require physical validation.

**HDR memory improvements:** one explicitly owned native NV21 buffer per accepted frame, small luminance proxies prepared during capture, no full-frame JNI copy. A bounded reusable pool keeps at most two small buffers. Moderate thermal load caps the burst at 8 frames (6 for exposures of at least 50 ms), severe load at 1. The status lists the limiting factor and available Java/system memory; the requested, delivered and useful counts are distinct. Camera, motion and memory safeguards remain. See [technical notes](Kitsu_Selfie_HDR_Memoria_Tecnico.md).

**HDR detail improvements:** spatial luma/chroma denoising uses a compact map of effective temporal support, quarter-pixel luminance sampling uses anti-ringing bicubic reconstruction, and facial alignment uses overlapping 32×32 patches at 16-pixel spacing (64-pixel background grid retained). FAST ISP noise reduction is requested for one/two planned frames only; for longer bursts prefer OFF if selected or MINIMAL when advertised. Detail processing may take longer; the prior native-buffer and thermal safeguards remain. See [technical notes](Kitsu_Selfie_HDR_Detalhes_Tecnico.md).

### Interface and recording controls (1.8.1)

The right-side ISO and shutter controls are visually about 30% smaller; their touch targets remain 48 dp. Tap either while recording to enter manual exposure from the active session's latest AE result, adjust the slider and tap AUTO to restore automatic exposure. Tapping Focus enables manual focus and opens a slider directly above REC; tap again to restore autofocus. Fixed-focus cameras cannot offer this slider. The front/rear switch is visible during recording, armed by default on compatible SDR video. The Tools option remains available to disable it before recording if GPU performance suffers. HDR, Steady, K-Log, Post profile and incompatible camera pairs restrict live switching. The switch may briefly pause video frames while the other camera opens.

The grid button now contains composition grids only. **Tools** includes selfie mirroring (Default, Mirrored, Real), front/rear switching during recording, and the live panel (off, brief, full). **Analog → LUT quality** provides Light and Quality using the existing preference. The quick 20/100 Mb/s bitrate shortcuts have been removed from the grid menu; the full bitrate slider remains in Video.

The original analog engine is retained. With an effect active, only the viewfinder buffer can be reduced; the encoder resolution and saved effect settings remain independent. Asynchronous preview analysis, ADAPT sampling, shader preparation, fixed viewfinder dimensions per take, and thumbnail caching limit unnecessary work. Actual throughput remains hardware-dependent.

## Language

The top camera bar contains a compact **EN / PT** button showing the current language. Tap PT to change to English (EN), or tap EN to return to Brazilian Portuguese (PT). The preference is stored locally and restored on launch. A language change refreshes the activity and is blocked during an active capture, countdown, calibration or save, to avoid interrupting those operations. This is an offline UI localization rather than machine translation over a network. XML resources, settings, help, gallery, filter labels, and many live messages are localized; low-level diagnostic strings and some unusual hardware messages may still appear in Portuguese. User-provided LUT names and file contents are not translated.

## Quick start

1. Grant camera access; grant microphone access only if you need audio capture/voice features.
2. Kitsu opens in Photo mode. Select Video for recording; the initial request is 1080p, 30 fps, H.264/AVC and 25 Mb/s, subject to hardware support.
3. Tap the **K I T S U** wordmark at the top to reveal Kitsu Selfie and Kitsu Steady. Both begin disabled in a new session. Each exposes its own controls only when enabled.
4. Select a lens and open the relevant panels for manual controls, filters, color, audio, framing and guides. Use **?** for contextual help.
5. Tap the thumbnail beside the shutter to open your Kitsu gallery. Wait for saving to finish before capturing again or changing the language.

## Features

| Area | Features and scope |
|---|---|
| Photography | JPEG, RAW_SENSOR/DNG when exposed by Camera2, selectable aspect ratios, timers, burst-related computational workflows, exposure and focus control, lens selection, image-processing options and low-light tools. RAW and hybrid paths are device-dependent; ordinary JPEG uses the camera pipeline. |
| Video | Resolution, frame rate, bitrate, supported MediaCodec formats, SDR/HDR modes where advertised, audio source and channel options, thermal protection, and coordinated recording finalization. H.264 is the conservative starting point; HEVC, VP9, AV1 and APV depend on OS/encoder and app policy. No upscaling or frame invention to claim unavailable recording modes. |
| Manual controls | Auto/manual exposure, ISO, shutter, EV, focus, white balance and Kelvin, zoom, anti-banding, lens and device capability settings, where Camera2 permits. |
| Monitoring | Composition grids and aspect guides, histogram, exposure/zebra/focus aids, audio metering and portrait/light metering tools. Overlays and paper UI are not burned into the recording. |
| Analog | 40 named grades (36 existing plus four appended grades), configurable intensity, virtual camera body/lens/film effects, grain, halation, glow, frames and film cadence (the legacy stylized-effect selector is retired in the preview). Includes Retinal, Obsidiana and Toned Asfalto/Penumbra. Analog presets affect compatible preview/capture/recording paths; not a claim of official film emulation. |
| My LUT | Import and manage compatible .cube tables, Kitsu recipes, adjust intensity/grade, preview and export supported LUT/recipes. Analog simulation is disabled when selecting the independent LUT path. |
| Color / K-Log | Kitsu's log-like image curve and flat profiles in compatible SDR video pipelines, including ISP/GPU hybrid and experimental raw processing paths. K-Log is not a guarantee of native RAW video, 10-bit output, or maximum dynamic range on every device. Select a matching conversion table in post-processing. |
| Steady | Optional native stabilization (OIS/EIS when supported) and software Natural, Cinema, Walking and Cinema+ modes; Rust-based tracking, motion estimation and crop compensation, with gyro input when available and image-based support when it is not. Performance and crop depend on lens, frame rate and scene. Calibration and Post profile are separate workflows; Post is intended for later stabilization with appropriate shutter guidance. |
| Kitsu Selfie | Opt-in front-facing photography: automatic, fast, maximum and classic adjustments for texture/noise/grain, subject to device and mode capabilities. Multi-frame fusion, RAW/YUV processing and experimental upscale/detail recovery use the in-project Kotlin/Rust pipeline. Captures may take longer; not guaranteed to improve every image. |
| In-recording lens switch | Available in compatible video configurations through its dedicated option. Front/rear switch uses compatible streams and recording clocks; Steady, HDR, K-Log or other incompatible paths can restrict it. |
| Gallery | Recent photos/videos created by this installation, filterable grid, image fit/fill, playback, selection, Android sharing and confirmed deletion. It does not request unrestricted access to the phone's media collection. |
| Voice and sound | Optional speech commands, with recognizer language matched to the UI language; microphone metering and supported audio settings. Android's speech provider may use network services even when on-device recognition is preferred. |

## Compatibility and recording notes

The available camera modes come from Camera2 characteristics, stream configuration and MediaCodec checks; manufacturer firmware can still reject advertised combinations. A filter that cannot connect to recording is reported instead of silently starting unfiltered capture. The film pipeline can reduce the viewfinder resolution or refresh rate on budget GPUs; the governor does not lower the saved effect quality. QHD at supported rates is allowed in compatible profiles; HDR, RAW, thermal and GPU restrictions still apply. Severe thermal status blocks new recording and critical status requests a normal stop.

On a POCO C65-class device, begin with SDR, 1080p/30 or 24 fps, H.264, then enable one optional processor at a time. No physical compatibility certification is claimed for this build. Check actual video duration, final frame, movement, sound and gallery publication.

## Updates

Open camera Options → Update. A manual check queries public GitHub Releases; automatic checking is optional (at most once per 24 hours, only while the camera is idle). Version codes, package IDs, signing-certificate fingerprints, release channel and GitHub-reported APK SHA-256 must match. The app opens the official release page only when requested and does not silently install APKs. Testing and stable releases are separated; see [production signing instructions](LEIA-ME_PUBLICAR.md). Production version 1.8.3 has versionCode 107 and requires the same signing key as 1.8.2 (106) and 1.8.1 (105).

## Privacy

The app declares CAMERA, RECORD_AUDIO and INTERNET. INTERNET is used by the read-only update checker to contact public GitHub releases over HTTPS; the checker does not upload media, accounts, diagnostic data or device identifiers. Automatic checks can be disabled and downloads are initiated by the user. Media is published through Android MediaStore, and settings are stored locally. The gallery can share selected files via Android's chooser. Optional system services (such as downloadable fonts and speech recognition) are subject to their provider's behavior. Sharing sends content to the user's selected app. No claim is made about third-party system-service data practices.

## Building from source
Install SDK 36, Build Tools 35.0.0, NDK r27c (27.2.12479018), Python 3, JDK 21, Rust 1.91.1 and the four targets in `rust-toolchain.toml`. The default build rebuilds Rust from Cargo.lock. This source ZIP contains no precompiled .so files.
```sh
./gradlew -PsignExternally=true :app:assembleRelease
```
On Windows use gradlew.bat. Production APK is unsigned until signed by the owner with the existing key. See [F-Droid preparation](tools/fdroid/README.md). -PrustOffline works once Cargo dependencies are cached.

## Project map

- `app/src/main/java/com/example/procam/` — camera sessions, controls, gallery, film, LUT, K-Log, Steady, Selfie and localization.
- `app/src/main/res/` — PT/EN resources, layouts, drawables, shader-related resources and bundled assets.
- `app/src/main/assets/kitsu_en.json` — offline dynamic label dictionary.
- `native/foxycore/` — Rust library and its Cargo.lock.
- `luts/` — source-distributed conversion and grading LUTs, not necessarily packaged in the app.
- `tools/` — technical checks, analysis and generation utilities.
- `docs/` and technical Markdown files — historical engineering documentation; not all earlier features remain active (KNCS is disabled in the current UI).
- `licenses/` — runtime, crate and asset inventories. `assets/third_party/` contains license notices included in the APK.

## Validation and roadmap

This revision introduces the compatible GitHub update checker and local production signing script, and retains the fix for an ICU regular-expression startup crash in the language switch, moves translation compilation out of Portuguese startup and adds a Portuguese fallback and ICU regression check. It retains the persistent touch language switch, neutral analog preset names, refreshed native binaries, bilingual documentation and license inventories. Native unit tests from the prior native rebuild: 60 passed, 4 intentionally ignored. 1.8: six Kotlin update policy tests and three translation tests passed. Fix 1: three Kotlin translation catalog tests passed and 159 generated ICU regular-expression templates were verified on the host. Android unit-test sources compile; the Robolectric runtime could not be downloaded in the build environment, so those tests were not executed successfully. No camera, audio, GPU or encoder was exercised on physical hardware. Test localization, camera capture, saving, rotation, gallery sharing and stabilization on real devices before publishing a stable release.

For the previous 1.8.2 revision, all nine exported LUTs and the KNCS data table were reproduced byte for byte. SR32 was regenerated twice from synthetic data; 61 Rust tests passed and 30 synthetic render comparisons with the previous weights were byte-identical. Two local unsigned APK builds, including a clean source tree, matched byte for byte. Full F-Droid buildserver and real-device verification remain pending. See [audit](AUDITORIA_FDROID_1.8.2.md).

## Credits and license

See [CONTRIBUTORS.md](CONTRIBUTORS.md), [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) and [AUDITORIA_LICENCAS.md](AUDITORIA_LICENCAS.md). The license for this revision is [GPL-3.0-only](LICENSE); the maintainer declaration and remaining release checks are recorded in [LICENSE_STATUS.md](LICENSE_STATUS.md). Versions already distributed under MIT retain their original grant; see [historical MIT notice](licenses/KITSU_MIT_THROUGH_1.8.1.txt). Third-party components and materials retain their own license terms; see the third-party notices. The maintainer declared the origin of Kitsu’s own materials; the audit records the evidence and limits of independent verification. Kitsu is not affiliated with third-party camera, film or editing brands.
