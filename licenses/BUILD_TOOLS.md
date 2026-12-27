# Build tooling notices / Avisos de ferramentas de compilação

The source archive contains the official Gradle 8.11.1 Wrapper JAR and launch
scripts. These Gradle artifacts are distributed by Gradle under Apache-2.0;
they are not relicensed under Kitsu's GPL-3.0-only. The Apache-2.0 text is
included in app/src/main/assets/third_party/Apache-2.0.txt.

O ZIP fonte contém o wrapper oficial do Gradle 8.11.1 (JAR e scripts), sob
Apache-2.0, não relicenciado pela GPL do Kitsu. O texto da Apache-2.0 está incluído
nos avisos de terceiros. O wrapper não faz parte do APK.

- Gradle source: https://github.com/gradle/gradle/tree/v8.11.1
- Official published hashes: https://gradle.org/release-checksums/
- 8.11.1 Wrapper JAR SHA-256:
  2db75c40782f5e8ba1fc278a5574bab070adccb2d21ca5a6e5ed840888448046
- 8.11.1 binary distribution SHA-256:
  f397b287023acdba1e9f6fc5ea72d22dd63669d59ed4a289a29b1a76eee151c6

Both hashes matched the locally used distribution and extracted/generated wrapper.
The source ZIP contains no SDK, NDK, Rust toolchain, JDK, Gradle distribution,
dependency caches, production keystore, nor precompiled native libraries.
