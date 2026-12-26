# Third-party notices / Avisos de terceiros

Kitsu's original code is licensed separately under LICENSE (MIT). This notice retains third-party licenses, and does not relicense third-party code or assets. / O código original do Kitsu é licenciado separadamente em LICENSE (MIT). Este aviso preserva as licenças de terceiros, sem relicenciar código ou materiais de terceiros.

The resolved Android runtime dependencies and the Cargo.lock inventory, including their versions, declared licenses, and available author metadata, are in `licenses/ANDROID_RUNTIME.md` and `licenses/RUST_DEPENDENCIES.md`. The corresponding tables and collected original license notices are also shipped in the APK under `assets/third_party/`.

As dependências Android efetivamente resolvidas e as dependências do Cargo.lock constam nos inventários acima. As licenças e avisos disponíveis nos pacotes originais estão incluídos no APK. O inventário Cargo inclui dependências de compilação e alvos não Android; não significa que todas sejam ligadas à biblioteca.

- AndroidX / Android Open Source Project, Kotlin / JetBrains and other Maven components: Apache License 2.0, per resolved POMs.
- Rust crates: licenses as specified in their original notices (MIT, Apache-2.0, Unicode-3.0, and alternative grants such as Unlicense). Rust standard-library attribution is in `rust-toolchain/COPYRIGHT-library.html`; the license texts accompanying that document are preserved. The compiler itself is not distributed in the APK.
- Oklab color-space reference: Björn Ottosson (2020), public-domain or MIT grant, https://bottosson.github.io/posts/oklab/. MIT notice included.
- Downloadable font descriptors (no font binary included): Cormorant Garamond (Cormorant Project Authors), JetBrains Mono (JetBrains Mono Project Authors), Plus Jakarta Sans (Plus Jakarta Sans Project Authors); SIL Open Font License 1.1. Upstream: https://github.com/CatharsisFonts/Cormorant ; https://github.com/JetBrains/JetBrainsMono ; https://github.com/tokotype/PlusJakartaSans.
- Android platform APIs and codecs remain subject to the applicable platform terms. This notice does not imply a grant of third-party patents or trademarks.

See / Veja: CONTRIBUTOR attribution in `CONTRIBUTORS.md`; licensing limitations in `AUDITORIA_LICENCAS.md`.
