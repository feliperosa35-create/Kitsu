# Third-party notices / Avisos de terceiros

The Kitsu 1.8.2 candidate uses GPL-3.0-only for the combined project and own materials, based on the maintainer's declaration. Prior MIT grants are preserved in licenses/KITSU_MIT_THROUGH_1.8.1.txt. This notice preserves third-party terms and does not relicense external materials. / O Kitsu 1.8.2 usa GPL-3.0-only para o projeto combinado e materiais próprios, conforme declaração do mantenedor. A MIT histórica permanece válida. Este aviso preserva as licenças e os créditos de terceiros.

The resolved Android runtime dependencies and the Cargo.lock inventory, including their versions, declared licenses, and available author metadata, are in `licenses/ANDROID_RUNTIME.md` and `licenses/RUST_DEPENDENCIES.md`. The corresponding tables and collected original license notices are also shipped in the APK under `assets/third_party/`.

As dependências Android efetivamente resolvidas e as dependências do Cargo.lock constam nos inventários acima. As licenças e avisos disponíveis nos pacotes originais estão incluídos no APK. O inventário Cargo inclui dependências de compilação e alvos não Android; não significa que todas sejam ligadas à biblioteca.

- AndroidX / Android Open Source Project, Kotlin / JetBrains and other Maven components: Apache License 2.0, per resolved POMs.
- Rust crates: licenses as specified in their original notices (MIT, Apache-2.0, Unicode-3.0, and alternative grants such as Unlicense). Rust standard-library attribution is in `rust-toolchain/COPYRIGHT-library.html`; the license texts accompanying that document are preserved. The compiler itself is not distributed in the APK.
- Oklab color-space reference: Björn Ottosson (2020), public-domain or MIT grant, https://bottosson.github.io/posts/oklab/. MIT notice included.
- Downloadable font descriptors (no font binary included): Cormorant Garamond (Cormorant Project Authors), JetBrains Mono (JetBrains Mono Project Authors), Plus Jakarta Sans (Plus Jakarta Sans Project Authors); SIL Open Font License 1.1. Upstream: https://github.com/CatharsisFonts/Cormorant ; https://github.com/JetBrains/JetBrainsMono ; https://github.com/tokotype/PlusJakartaSans.
- Android platform APIs and codecs remain subject to the applicable platform terms. This notice does not imply a grant of third-party patents or trademarks.

See / Veja: CONTRIBUTOR attribution in `CONTRIBUTORS.md`; licensing limitations in `AUDITORIA_LICENCAS.md`.


## Color-renderer architectural references / Referências de arquitetura de cor (Kitsu Beta 5)

- **libplacebo contributors** — https://github.com/haasn/libplacebo ; shader composition and caching documentation: https://github.com/haasn/libplacebo/blob/master/docs/glsl.md ; bounded binary/cache API: https://github.com/haasn/libplacebo/blob/master/src/include/libplacebo/cache.h . Reference for per-pass binary reuse, bounded GPU resource caching, and avoiding redundant parameter uploads.
- **OpenColorIO contributors / Academy Software Foundation** — https://github.com/AcademySoftwareFoundation/OpenColorIO ; GPU processor and shader description: https://opencolorio.readthedocs.io/en/stable/api/processors.html and https://opencolorio.readthedocs.io/en/stable/api/shaders.html ; LUT composition and shaper concepts: https://opencolorio.readthedocs.io/en/stable/guides/using_ocio/using_ocio.html .

Kitsu Beta 5 contains independently written Kotlin/OpenGL ES implementations informed by these publicly documented techniques. Neither library is linked, bundled, or copied; no endorsement or affiliation is implied. Upstream projects retain their own licenses. / O Kitsu Beta 5 usa implementação própria, em Kotlin/OpenGL ES, inspirada nas técnicas documentadas. Nenhuma das bibliotecas foi incorporada, vinculada ou copiada; não há vínculo ou endosso. As licenças dos projetos originais permanecem inalteradas.
