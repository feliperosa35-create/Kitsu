<#
Sign Kitsu 1.8.3 (107) with the existing 1.8.0 production key.
Passwords are requested locally by apksigner; no password arguments or files.
The 1.8.0 certificate is pinned so a different key cannot produce a release.
#>
param(
    [Parameter(Mandatory=$true)][string]$KeyStore,
    [string]$Alias = 'kitsu',
    [Parameter(Mandatory=$true)][string]$OutputDir,
    [string]$BuildToolsVersion = '35.0.0',
    [string]$UnsignedApk = ''
)
$ErrorActionPreference = 'Stop'
$ExpectedCert = 'f1c95bedbea23693ba017247ae43a55a5bb2a96e38a6e9c2446c64d088694c38'
$Project = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
$KeyStore = [IO.Path]::GetFullPath($KeyStore)
$OutputDir = [IO.Path]::GetFullPath($OutputDir)
if ($UnsignedApk) { $UnsignedApk = [IO.Path]::GetFullPath($UnsignedApk) }
$prefix = $Project.TrimEnd([char[]]@('\','/')) + [IO.Path]::DirectorySeparatorChar
if ($KeyStore.StartsWith($prefix,[StringComparison]::OrdinalIgnoreCase)) {
    throw 'The private keystore must be outside the project tree.'
}
if ($OutputDir.StartsWith($prefix,[StringComparison]::OrdinalIgnoreCase)) {
    throw 'Choose an output directory outside the project tree.'
}
if (!(Test-Path -LiteralPath $KeyStore -PathType Leaf)) {
    throw 'Original Kitsu 1.8.0 key not found. Locate or restore it. Do not create a new key.'
}
if (!$env:JAVA_HOME) {
    $jbr=Join-Path $env:ProgramFiles 'Android\Android Studio\jbr'
    if (Test-Path -LiteralPath (Join-Path $jbr 'bin\java.exe')) { $env:JAVA_HOME=$jbr }
}
$sdk=if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
$bt=Join-Path $sdk "build-tools\$BuildToolsVersion"
$aapt=Join-Path $bt 'aapt.exe'
$align=Join-Path $bt 'zipalign.exe'
$signer=Join-Path $bt 'apksigner.bat'
foreach ($tool in @($aapt,$align,$signer)) {
    if (!(Test-Path -LiteralPath $tool)) { throw "Missing Android SDK tool: $tool. Install Android Build Tools $BuildToolsVersion." }
}
$apk=Join-Path $OutputDir 'Kitsu.apk'
$manifestPath=Join-Path $OutputDir 'kitsu-update-stable.json'
if ((Test-Path -LiteralPath $apk) -or (Test-Path -LiteralPath $manifestPath)) {
    throw 'Output already exists. Move previous artifacts to a separate folder first.'
}
Push-Location $Project
try {
    $unsigned=$UnsignedApk
    if (!$unsigned) {
        $kitApk=Join-Path $Project 'Kitsu_Nao_Assinado.apk'
        if (Test-Path -LiteralPath $kitApk) {
            $unsigned=$kitApk
        } else {
            & .\gradlew.bat '-PsignExternally=true' ':app:assembleRelease'
            if ($LASTEXITCODE -ne 0) { throw 'Production build failed.' }
            $unsigned=Join-Path $Project 'app\build\outputs\apk\release\app-release-unsigned.apk'
        }
    }
    if (!(Test-Path -LiteralPath $unsigned -PathType Leaf)) { throw 'Unsigned production APK not found.' }
    $badging=(& $aapt dump badging $unsigned | Out-String)
    if ($LASTEXITCODE -ne 0) { throw 'Unable to inspect APK metadata.' }
    if ($badging -notmatch "package: name='io\.github\.feliperosa35_create\.kitsu' versionCode='107' versionName='1\.8\.3'") {
        throw 'Wrong package or version. Expected Kitsu production 1.8.3 (107).'
    }
    $temp=Join-Path ([IO.Path]::GetTempPath()) "kitsu-sign-$([Guid]::NewGuid())"
    New-Item -ItemType Directory -Path $temp | Out-Null
    try {
        $aligned=Join-Path $temp 'aligned.apk'
        $candidate=Join-Path $temp 'Kitsu.apk'
        $metadata=Join-Path $temp 'kitsu-update-stable.json'
        & $align -f -P 16 4 $unsigned $aligned
        if ($LASTEXITCODE -ne 0) { throw 'zipalign failed.' }
        Write-Host 'Enter your EXISTING Kitsu production keystore password when prompted.'
        & $signer sign --ks $KeyStore --ks-key-alias $Alias --out $candidate $aligned
        if ($LASTEXITCODE -ne 0) { throw 'Signing failed.' }
        & $align -c -P 16 4 $candidate
        if ($LASTEXITCODE -ne 0) { throw 'Signed APK alignment verification failed.' }
        $verify=(& $signer verify --verbose --print-certs $candidate | Out-String)
        if ($LASTEXITCODE -ne 0) { throw 'APK signature verification failed.' }
        $certs=[regex]::Matches($verify,'(?i)Signer #\d+ certificate SHA-256 digest:\s*([0-9a-f]{64})')
        if ($certs.Count -ne 1) { throw 'Exactly one signing certificate is required.' }
        $cert=$certs[0].Groups[1].Value.ToLowerInvariant()
        if ($cert -ne $ExpectedCert) { throw 'Wrong signing key. It does not match Kitsu 1.8.0. No release exported.' }
        $sha=(Get-FileHash -Algorithm SHA256 -LiteralPath $candidate).Hash.ToLowerInvariant()
        $manifest=[ordered]@{schema=1; applicationId='io.github.feliperosa35_create.kitsu'; versionCode=107; versionName='1.8.3'; apk='Kitsu.apk'; sha256=$sha; signerSha256=$cert}
        [IO.File]::WriteAllText($metadata,($manifest | ConvertTo-Json),[Text.UTF8Encoding]::new($false))
        New-Item -ItemType Directory -Path $OutputDir -Force | Out-Null
        # No release files are written until all checks pass. Never overwrite prior releases.
        if ((Test-Path -LiteralPath $apk) -or (Test-Path -LiteralPath $manifestPath)) { throw 'Output already exists.' }
        [IO.File]::Copy($candidate,$apk,$false)
        [IO.File]::Copy($metadata,$manifestPath,$false)
        Write-Host "Signed APK: $apk"
        Write-Host "Update metadata: $manifestPath"
        Write-Host "APK SHA-256: $sha"
        Write-Host "Signing certificate SHA-256: $cert"
        Write-Host 'Certificate matches Kitsu 1.8.0. Test updating the installed stable app without uninstalling it.'
        Write-Host 'RELEASE CANDIDATE: do not publish before upgrade test and maintainer approval. Never share the keystore or password.'
    } finally { Remove-Item -LiteralPath $temp -Recurse -Force }
} finally { Pop-Location }
