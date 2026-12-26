<#
Create the private signing key locally, then sign an Android production APK.
No password is accepted as a command-line parameter or written to a properties file.
Run from Windows PowerShell (or PowerShell 7) on the maintainer's own computer.
#>
param(
    [switch]$CreateKey,
    [string]$KeyStore = (Join-Path $env:USERPROFILE 'Kitsu-Private\kitsu-release.jks'),
    [string]$Alias = 'kitsu',
    [string]$OutputDir = (Join-Path $env:USERPROFILE 'Kitsu-Releases'),
    [string]$BuildToolsVersion = '35.0.0',
    [string]$UnsignedApk = ''
)
$ErrorActionPreference = 'Stop'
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
$keytool = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin\keytool.exe' } else { 'keytool.exe' }
if ($CreateKey) {
    if (Test-Path -LiteralPath $KeyStore) { throw 'Key already exists. Never overwrite a release key.' }
    New-Item -ItemType Directory -Path (Split-Path -Parent $KeyStore) -Force | Out-Null
    Write-Host "Create your signing key: $KeyStore"
    Write-Host 'Enter a unique, strong password when keytool asks. Store it in your own password manager.'
    & $keytool -genkeypair -v -storetype JKS -keystore $KeyStore -alias $Alias -keyalg RSA -keysize 3072 -validity 18263 -dname 'CN=Kitsu,O=Kitsu,C=BR'
    if ($LASTEXITCODE -ne 0) { throw 'Key creation failed.' }
    Write-Host 'Key created. Make protected backups before signing. Do not upload the JKS or password.'
    exit 0
}
if (!(Test-Path -LiteralPath $KeyStore)) { throw 'Key missing. Run this script with -CreateKey first.' }
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
$bt=Join-Path $sdk "build-tools\$BuildToolsVersion"
$aapt=Join-Path $bt 'aapt.exe'
$align=Join-Path $bt 'zipalign.exe'
$signer=Join-Path $bt 'apksigner.bat'
foreach($tool in @($aapt,$align,$signer)) {
    if (!(Test-Path -LiteralPath $tool)) { throw "Missing Android SDK tool: $tool. Install Android Build Tools $BuildToolsVersion." }
}
Push-Location $Project
try {
    if ($UnsignedApk) {
        $unsigned=$UnsignedApk
    } else {
        & .\gradlew.bat '-Prust=false' '-PsignExternally=true' ':app:assembleRelease'
        if ($LASTEXITCODE -ne 0) { throw 'Production build failed.' }
        $unsigned=Join-Path $Project 'app\build\outputs\apk\release\app-release-unsigned.apk'
    }
    if (!(Test-Path -LiteralPath $unsigned)) { throw 'Unsigned APK not found. Do not sign a different variant.' }
    $badgingBefore=(& $aapt dump badging $unsigned | Out-String)
    if ($LASTEXITCODE -ne 0) { throw 'Unable to inspect APK metadata.' }
    $match=[regex]::Match($badgingBefore,"package: name='io\.github\.feliperosa35_create\.kitsu' versionCode='(\d+)' versionName='([A-Za-z0-9][A-Za-z0-9._-]{0,119})'")
    if (!$match.Success) { throw 'APK metadata is not the expected production package.' }
    $code=[long]$match.Groups[1].Value; $version=$match.Groups[2].Value
    New-Item -ItemType Directory -Path $OutputDir -Force | Out-Null
    $apkName="Kitsu-$version.apk"
    $apk=Join-Path $OutputDir $apkName
    $manifestPath=Join-Path $OutputDir 'kitsu-update-stable.json'
    if ((Test-Path -LiteralPath $apk) -or (Test-Path -LiteralPath $manifestPath)) {
        throw 'Output already exists. Move previous artifacts to a separate folder before generating another release.'
    }
    $aligned=Join-Path ([IO.Path]::GetTempPath()) "kitsu-aligned-$([Guid]::NewGuid()).apk"
    try {
        & $align -f -P 16 4 $unsigned $aligned
        if ($LASTEXITCODE -ne 0) { throw 'zipalign failed.' }
        # apksigner prompts interactively for the keystore/key password; do not add password arguments.
        & $signer sign --ks $KeyStore --ks-key-alias $Alias --out $apk $aligned
        if ($LASTEXITCODE -ne 0) { throw 'Signing failed.' }
        & $align -c -P 16 4 $apk
        if ($LASTEXITCODE -ne 0) { throw 'Signed APK alignment verification failed.' }
        $verify=(& $signer verify --verbose --print-certs $apk | Out-String)
        if ($LASTEXITCODE -ne 0) { throw 'APK signature verification failed.' }
        $certs=[regex]::Matches($verify,'(?i)Signer #\d+ certificate SHA-256 digest:\s*([0-9a-f]{64})')
        if ($verify -match 'CN=Android Debug') { throw 'Debug certificates are not valid for production publishing.' }
        if ($certs.Count -ne 1) { throw 'Exactly one signing certificate is required by the update checker.' }
        $cert=$certs[0].Groups[1].Value.ToLowerInvariant()
        $sha=(Get-FileHash -Algorithm SHA256 -LiteralPath $apk).Hash.ToLowerInvariant()
        $manifest=[ordered]@{schema=1; applicationId='io.github.feliperosa35_create.kitsu'; versionCode=$code; versionName=$version; apk=$apkName; sha256=$sha; signerSha256=$cert}
        [IO.File]::WriteAllText($manifestPath,($manifest | ConvertTo-Json),[Text.UTF8Encoding]::new($false))
        Write-Host "Signed APK: $apk"
        Write-Host "Update metadata: $manifestPath"
        Write-Host "APK SHA-256: $sha"
        Write-Host "Signing certificate SHA-256: $cert"
        Write-Host 'Test this APK before publishing. Upload only the APK and update JSON, never the keystore.'
    } finally {
        if(Test-Path -LiteralPath $aligned) { Remove-Item -LiteralPath $aligned -Force }
    }
} finally { Pop-Location }
