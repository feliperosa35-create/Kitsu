# Execute com PowerShell, Kotlin CLI 1.9.24 e Java 17 ou superior.
param([switch]$WithRust)
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
$src = Join-Path $root 'app/src/main/java/com/example/procam'
$scratch = Join-Path ([System.IO.Path]::GetTempPath()) ('kitsu-lut-tests-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $scratch | Out-Null
$cube = Join-Path $scratch 'Cube.kt'
$jar = Join-Path $scratch 'checks.jar'
# O parser é independente do armazenamento do Android. Compila o trecho real do projeto.
$source = Get-Content -LiteralPath (Join-Path $src 'FilmLut.kt') -Raw -Encoding UTF8
$first = $source.IndexOf('class Lut(')
$last = $source.IndexOf('/** LUTs importadas')
if ($first -lt 0 -or $last -le $first) { throw 'Confira o arquivo FilmLut.kt.' }
$code = 'package com.example.procam' + [Environment]::NewLine + $source.Substring($first,$last-$first)
[System.IO.File]::WriteAllText($cube,$code,[System.Text.UTF8Encoding]::new($false))
$files = @('FilmLook.kt','FilmGrades.kt','CineGrade.kt','Obsidiana.kt','Toned.kt','NativeCore.kt','LutColor.kt','LutRecipe.kt','LutSampler.kt') | ForEach-Object { Join-Path $src $_ }
$checks = Join-Path $PSScriptRoot 'LutChecks.kt'
kotlinc @files $cube $checks -jvm-target 17 -include-runtime -d $jar
if ($LASTEXITCODE -ne 0) { throw 'Erro de compilação Kotlin.' }
java -Xmx128m "-Djava.library.path=$scratch" -cp $jar com.example.procam.LutChecksKt
if ($LASTEXITCODE -ne 0) { throw 'Teste Kotlin falhou.' }
if ($WithRust) {
    $manifest = Join-Path $root 'native/foxycore/Cargo.toml'
    $target = Join-Path $scratch 'target'
    cargo test --manifest-path $manifest --target-dir $target --locked --release --lib
    if ($LASTEXITCODE -ne 0) { throw 'Testes Rust falharam.' }
    cargo build --manifest-path $manifest --target-dir $target --locked --release
    if ($LASTEXITCODE -ne 0) { throw 'Compilação Rust falhou.' }
    java -Xmx128m "-Djava.library.path=$target/release" -cp $jar com.example.procam.LutChecksKt
    if ($LASTEXITCODE -ne 0) { throw 'Teste via JNI falhou.' }
}
Write-Output "Resultados locais em $scratch"
