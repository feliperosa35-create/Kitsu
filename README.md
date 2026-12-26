# Kitsu Camera

[Português (Brasil)](README.pt-BR.md) · [Credits and contributors](CONTRIBUTORS.md) · [Third-party licenses](THIRD_PARTY_NOTICES.md) · [License review (PT-BR)](AUDITORIA_LICENCAS.md) · [Privacy](PRIVACY.md) · [Changelog](CHANGELOG.md)

Kitsu is an Android camera project focused on manual photography, cinematic video, on-device color processing, and computational imaging on a wide range of mobile hardware. It uses Kotlin, Java interoperability, Rust/JNI, Camera2, MediaCodec, and OpenGL ES. Its camera controls and processing paths are selected according to device capabilities rather than promising features that a sensor or encoder cannot provide.

## Version and installation

**1.8.0-en-pt-update-test** (internal version 9), Android 10 / API 29 or later, target API 36. The test APK in GitHub Releases is an independently identified film-test build, `io.github.feliperosa35_create.kitsu.paperlab.filme.updater`, with display name Kitsu. It coexists with the Fix 1 test package and does not replace it. It is not the production package `io.github.feliperosa35_create.kitsu`.

The APK contains arm64-v8a, armeabi-v7a, x86_64 and x86 Rust libraries. Android requires the same signature to update an existing package. This build is signed with a local debug key, not the owner's production signing key; if signatures differ, keep your media backed up and do not uninstall an existing app just to force an update. Only install from a trusted source.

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
| Analog | 40 named grades (36 existing plus four appended grades), configurable intensity, virtual camera body/lens/film effects, grain, halation, glow, frames, stylized effects and film cadence. Includes Retinal, Obsidiana and Toned Asfalto/Penumbra. Analog presets affect compatible preview/capture/recording paths; not a claim of official film emulation. |
| My LUT | Import and manage compatible .cube tables, Kitsu recipes, adjust intensity/grade, preview and export supported LUT/recipes. Analog simulation is disabled when selecting the independent LUT path. |
| Color / K-Log | Kitsu's log-like image curve and flat profiles in compatible SDR video pipelines, including ISP/GPU hybrid and experimental raw processing paths. K-Log is not a guarantee of native RAW video, 10-bit output, or maximum dynamic range on every device. Select a matching conversion table in post-processing. |
| Steady | Optional native stabilization (OIS/EIS when supported) and software Natural, Cinema, Walking and Cinema+ modes; Rust-based tracking, motion estimation and crop compensation, with gyro input when available and image-based support when it is not. Performance and crop depend on lens, frame rate and scene. Calibration and Post profile are separate workflows; Post is intended for later stabilization with appropriate shutter guidance. |
| Kitsu Selfie | Opt-in front-facing photography: automatic, fast, maximum and classic adjustments for texture/noise/grain, subject to device and mode capabilities. Multi-frame fusion, RAW/YUV processing and experimental upscale/detail recovery use the in-project Kotlin/Rust pipeline. Captures may take longer; not guaranteed to improve every image. |
| In-recording lens switch | Available in compatible video configurations through its dedicated option. Front/rear switch uses compatible streams and recording clocks; Steady, HDR, K-Log or other incompatible paths can restrict it. |
| Gallery | Recent photos/videos created by this installation, filterable grid, image fit/fill, playback, selection, Android sharing and confirmed deletion. It does not request unrestricted access to the phone's media collection. |
| Voice and sound | Optional speech commands, with recognizer language matched to the UI language; microphone metering and supported audio settings. Android's speech provider may use network services even when on-device recognition is preferred. |

## Compatibility and recording notes

The available camera modes come from Camera2 characteristics, stream configuration and MediaCodec checks; manufacturer firmware can still reject advertised combinations. A filter that cannot connect to recording is reported instead of silently starting unfiltered capture. The film pipeline may reduce expensive effects on budget GPUs. QHD at supported rates is allowed in compatible profiles; HDR, RAW, thermal and GPU restrictions still apply. Severe thermal status blocks new recording and critical status requests a normal stop.

On a POCO C65-class device, begin with SDR, 1080p/30 or 24 fps, H.264, then enable one optional processor at a time. No physical compatibility certification is claimed for this build. Check actual video duration, final frame, movement, sound and gallery publication.

## Updates

Open camera Options → Update. A manual check queries public GitHub Releases; automatic checking is optional (at most once per 24 hours, only while the camera is idle). Version codes, package IDs, signing-certificate fingerprints, release channel and GitHub-reported APK SHA-256 must match. The app opens the official release page only when requested and does not silently install APKs. Testing and stable releases are separated; see [production signing instructions](LEIA-ME_PUBLICAR.md). Production 1.8.0 has versionCode 100 and requires the maintainer’s own key.

## Privacy

The app declares CAMERA, RECORD_AUDIO and INTERNET. INTERNET is used by the read-only update checker to contact public GitHub releases over HTTPS; the checker does not upload media, accounts, diagnostic data or device identifiers. Automatic checks can be disabled and downloads are initiated by the user. Media is published through Android MediaStore, and settings are stored locally. The gallery can share selected files via Android's chooser. Optional system services (such as downloadable fonts and speech recognition) are subject to their provider's behavior. Sharing sends content to the user's selected app. No claim is made about third-party system-service data practices.

## Building from source

Install Android SDK 36, Android build tools, a compatible JDK (17 or later), and use the included Gradle wrapper. Build the same film-test variant with the bundled native libraries:

```sh
./gradlew -PpaperLab -PfilmTest -PupdateLab -Prust=false :app:assembleDebug
```

On Windows use `gradlew.bat`. Output: `app/build/outputs/apk/debug/app-debug.apk`.

For native builds install Rust, rustup Android targets, NDK and cargo-ndk; use `-Prust=true` (see `app/build.gradle.kts`). The included shared objects were rebuilt from the current Rust source with NDK r27c, API 29 and 16 KiB segment alignment. Production release builds need the maintainer's private key and `keystore.properties`; never commit either. The test variant is distinct from production. The four verified native binaries from this version are included for the prebuilt-library build; use the Rust build described above to regenerate them from source.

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

## Credits and license

See [CONTRIBUTORS.md](CONTRIBUTORS.md), [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) and [AUDITORIA_LICENCAS.md](AUDITORIA_LICENCAS.md). Kitsu’s original code is distributed under the [MIT License](LICENSE), as selected by the maintainer. Third-party components and materials retain their own license terms; see the third-party notices. The initial archive did not establish the full provenance of every asset or contribution; the audit records those limitations. Kitsu is not affiliated with third-party camera, film or editing brands.
