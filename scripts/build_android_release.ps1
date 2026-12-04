[CmdletBinding()]
param()

$ErrorActionPreference = "Stop"

$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$WebDir = Join-Path $RepoRoot "web"
$BaselineJson = Join-Path $RepoRoot "data\baseline_hazards.json"
$AndroidDir = Join-Path $RepoRoot "android"
$AssetsWwwDir = Join-Path $AndroidDir "app\src\main\assets\www"
$MonetizationConfigPath = Join-Path $AssetsWwwDir "monetization-config.json"
$StoreReleaseDir = Join-Path $RepoRoot "store-release"
$FinalApkPath = Join-Path $StoreReleaseDir "AegisGlobe-v1.0.0-release.apk"

$BuildToolsDir = "D:\Android\Sdk\build-tools\34.0.0"
if (-not (Test-Path $BuildToolsDir)) {
    $BuildToolsParent = "D:\Android\Sdk\build-tools"
    if (Test-Path $BuildToolsParent) {
        $Latest = Get-ChildItem $BuildToolsParent -Directory | Sort-Object Name -Descending | Select-Object -First 1
        if ($Latest) { $BuildToolsDir = $Latest.FullName }
    }
}
$ZipAlignExe = Join-Path $BuildToolsDir "zipalign.exe"
$ApkSignerBat = Join-Path $BuildToolsDir "apksigner.bat"
$Aapt2Exe = Join-Path $BuildToolsDir "aapt2.exe"

foreach ($tool in @($ZipAlignExe, $ApkSignerBat, $Aapt2Exe)) {
    if (-not (Test-Path $tool)) {
        throw "Required Android build tool not found: $tool"
    }
}

Write-Host "[1/5] Syncing web/ and baseline_hazards.json -> android/app/src/main/assets/www/ ..."
$PreservedMonetization = $null
if (Test-Path $MonetizationConfigPath) {
    $PreservedMonetization = Get-Content -Path $MonetizationConfigPath -Raw -Encoding UTF8
}

if (Test-Path $AssetsWwwDir) {
    Remove-Item -Path $AssetsWwwDir -Recurse -Force
}
New-Item -ItemType Directory -Path $AssetsWwwDir -Force | Out-Null

Copy-Item -Path (Join-Path $WebDir "*") -Destination $AssetsWwwDir -Recurse -Force
if (-not (Test-Path $BaselineJson)) {
    throw "Missing baseline hazards snapshot: $BaselineJson"
}
Copy-Item -Path $BaselineJson -Destination (Join-Path $AssetsWwwDir "baseline_hazards.json") -Force

if ($null -ne $PreservedMonetization -and $PreservedMonetization.Trim().Length -gt 0) {
    [System.IO.File]::WriteAllText($MonetizationConfigPath, $PreservedMonetization, (New-Object System.Text.UTF8Encoding($false)))
} elseif (-not (Test-Path $MonetizationConfigPath)) {
    $DefaultConfig = @'
{
  "admob_enabled": false,
  "admob_banner_unit_id": "",
  "aads_unit_id": "",
  "web_footnote_enabled": false,
  "remote_config_url": "https://cryptoprince9.github.io/aegisglobe-disaster-command/monetization-config.json"
}
'@
    [System.IO.File]::WriteAllText($MonetizationConfigPath, $DefaultConfig.Trim() + "`n", (New-Object System.Text.UTF8Encoding($false)))
}

Write-Host "[2/5] Ensuring non-debug 27-year RSA release keystore outside Git..."
$UserAndroidDir = Join-Path $env:USERPROFILE ".android"
New-Item -ItemType Directory -Path $UserAndroidDir -Force | Out-Null
$KeystorePath = Join-Path $UserAndroidDir "aegisglobe-release.jks"
$KeystoreSecretPath = Join-Path $UserAndroidDir "aegisglobe-release-ks.txt"

if (-not (Test-Path $KeystorePath)) {
    if (-not (Test-Path $KeystoreSecretPath)) {
        $Alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
        $Bytes = New-Object byte[] 28
        $Rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
        $Rng.GetBytes($Bytes)
        $Chars = for ($i = 0; $i -lt $Bytes.Length; $i++) {
            $Alphabet[$Bytes[$i] % $Alphabet.Length]
        }
        $RandomPass = -join $Chars
        [System.IO.File]::WriteAllText($KeystoreSecretPath, $RandomPass, (New-Object System.Text.UTF8Encoding($false)))
    }
    $KsPass = (Get-Content -Path $KeystoreSecretPath -Raw -Encoding UTF8).Trim()
    if ($KsPass.Length -lt 12) {
        throw "Keystore password file is unexpectedly short: $KeystoreSecretPath"
    }

    $KeytoolExe = "keytool"
    if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME "bin\keytool.exe"))) {
        $KeytoolExe = Join-Path $env:JAVA_HOME "bin\keytool.exe"
    }

    & $KeytoolExe -genkeypair -noprompt `
        -keystore $KeystorePath `
        -storetype JKS `
        -alias aegisglobe `
        -keyalg RSA `
        -keysize 2048 `
        -validity 9855 `
        -storepass $KsPass `
        -keypass $KsPass `
        -dname "CN=AegisGlobe Command, OU=Engineering, O=AegisGlobe, L=Global, S=Global, C=US"
    if ($LASTEXITCODE -ne 0) {
        throw "keytool failed with exit code $LASTEXITCODE"
    }
} elseif (-not (Test-Path $KeystoreSecretPath)) {
    throw "Keystore exists at $KeystorePath but secret file is missing at $KeystoreSecretPath"
}

Write-Host "[3/5] Building Android Release APK & running Release Unit Tests via Gradle..."
Push-Location $AndroidDir
try {
    & .\gradlew.bat assembleRelease testReleaseUnitTest --no-daemon --console=plain
    if ($LASTEXITCODE -ne 0) {
        throw "Gradle build/tests failed with exit code $LASTEXITCODE"
    }
} finally {
    Pop-Location
}

$ReleaseOutDir = Join-Path $AndroidDir "app\build\outputs\apk\release"
$UnsignedApk = Join-Path $ReleaseOutDir "app-release-unsigned.apk"
if (-not (Test-Path $UnsignedApk)) {
    $FallbackApk = Join-Path $ReleaseOutDir "app-release.apk"
    if (Test-Path $FallbackApk) {
        $UnsignedApk = $FallbackApk
    } else {
        throw "Release APK not found in $ReleaseOutDir"
    }
}

Write-Host "[4/5] Aligning (zipalign -p -f 4) and signing APK (v1 + v2 + v3)..."
New-Item -ItemType Directory -Path $StoreReleaseDir -Force | Out-Null
$AlignedApkPath = Join-Path $StoreReleaseDir "AegisGlobe-v1.0.0-aligned-temp.apk"
if (Test-Path $AlignedApkPath) { Remove-Item -Path $AlignedApkPath -Force }
if (Test-Path $FinalApkPath) { Remove-Item -Path $FinalApkPath -Force }

& $ZipAlignExe -p -f 4 $UnsignedApk $AlignedApkPath
if ($LASTEXITCODE -ne 0) {
    throw "zipalign failed with exit code $LASTEXITCODE"
}

& $ApkSignerBat sign `
    --ks $KeystorePath `
    --ks-key-alias aegisglobe `
    --ks-pass "file:$KeystoreSecretPath" `
    --v1-signing-enabled true `
    --v2-signing-enabled true `
    --v3-signing-enabled true `
    --out $FinalApkPath `
    $AlignedApkPath
if ($LASTEXITCODE -ne 0) {
    throw "apksigner sign failed with exit code $LASTEXITCODE"
}
if (Test-Path $AlignedApkPath) { Remove-Item -Path $AlignedApkPath -Force }

Write-Host "[5/5] Verifying APK signature and manifest badging..."
& $ApkSignerBat verify --verbose --print-certs $FinalApkPath
if ($LASTEXITCODE -ne 0) {
    throw "apksigner verify failed with exit code $LASTEXITCODE"
}

$BadgingOutput = & $Aapt2Exe dump badging $FinalApkPath
if ($LASTEXITCODE -ne 0) {
    throw "aapt2 dump badging failed with exit code $LASTEXITCODE"
}
$BadgingOutput | Select-String -Pattern "^(package:|sdkVersion:|targetSdkVersion:|application-label:|launchable-activity:|  uses-feature)" | ForEach-Object { Write-Host $_.Line }

$ApkInfo = Get-Item $FinalApkPath
$SizeMb = [Math]::Round($ApkInfo.Length / 1MB, 2)
Write-Host ""
Write-Host "Release APK built & verified: $FinalApkPath ($($ApkInfo.Length) bytes / $SizeMb MB)"
