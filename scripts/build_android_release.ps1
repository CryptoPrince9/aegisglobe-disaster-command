[CmdletBinding()]
param()

$ErrorActionPreference = "Stop"

$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$WebDir = Join-Path $RepoRoot "web"
$BaselineJson = Join-Path $RepoRoot "data\baseline_hazards.json"
$InformJson = Join-Path $RepoRoot "data\inform_risk.json"
$AndroidDir = Join-Path $RepoRoot "android"
$AssetsWwwDir = Join-Path $AndroidDir "app\src\main\assets\www"
$MonetizationConfigPath = Join-Path $AssetsWwwDir "monetization-config.json"
$StoreReleaseDir = Join-Path $RepoRoot "store-release"
$DirectApkPath = Join-Path $StoreReleaseDir "AegisGlobe-v1.2.0-release.apk"
$AmazonApkPath = Join-Path $StoreReleaseDir "AegisGlobe-v1.2.0-amazon.apk"

$SdkRoot = if ($env:ANDROID_HOME -and (Test-Path $env:ANDROID_HOME)) {
    $env:ANDROID_HOME
} elseif ($env:ANDROID_SDK_ROOT -and (Test-Path $env:ANDROID_SDK_ROOT)) {
    $env:ANDROID_SDK_ROOT
} else {
    "D:\Android\Sdk"
}
$BuildToolsDir = Join-Path $SdkRoot "build-tools\34.0.0"
if (-not (Test-Path $BuildToolsDir)) {
    $BuildToolsParent = Join-Path $SdkRoot "build-tools"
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

Write-Host "[1/5] Syncing web/, baseline_hazards.json, and inform_risk.json -> android/app/src/main/assets/www/ ..."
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
if (Test-Path $InformJson) {
    $AssetsDataDir = Join-Path $AssetsWwwDir "data"
    New-Item -ItemType Directory -Path $AssetsDataDir -Force | Out-Null
    Copy-Item -Path $InformJson -Destination (Join-Path $AssetsDataDir "inform_risk.json") -Force
}

if ($null -ne $PreservedMonetization -and $PreservedMonetization.Trim().Length -gt 0) {
    [System.IO.File]::WriteAllText($MonetizationConfigPath, $PreservedMonetization, (New-Object System.Text.UTF8Encoding($false)))
} elseif (-not (Test-Path $MonetizationConfigPath)) {
    $DefaultConfig = @'
{
  "aads_unit_id": "2463487",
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

Write-Host "[3/5] Building Direct + Amazon Release APKs & running Release Unit Tests via Gradle..."
Push-Location $AndroidDir
try {
    & .\gradlew.bat assembleDirectRelease assembleAmazonRelease testDirectReleaseUnitTest testAmazonReleaseUnitTest --no-daemon --console=plain
    if ($LASTEXITCODE -ne 0) {
        throw "Gradle build/tests failed with exit code $LASTEXITCODE"
    }
} finally {
    Pop-Location
}

function Sign-And-Verify-Flavor {
    param(
        [string]$FlavorName,
        [string]$UnsignedPath,
        [string]$OutApkPath
    )
    if (-not (Test-Path $UnsignedPath)) {
        throw "Release APK not found for flavor ${FlavorName}: $UnsignedPath"
    }
    $AlignedPath = Join-Path $StoreReleaseDir "AegisGlobe-v1.2.0-${FlavorName}-aligned-temp.apk"
    if (Test-Path $AlignedPath) { Remove-Item -Path $AlignedPath -Force }
    if (Test-Path $OutApkPath) { Remove-Item -Path $OutApkPath -Force }

    & $ZipAlignExe -p -f 4 $UnsignedPath $AlignedPath
    if ($LASTEXITCODE -ne 0) { throw "zipalign failed for $FlavorName" }

    & $ApkSignerBat sign `
        --ks $KeystorePath `
        --ks-key-alias aegisglobe `
        --ks-pass "file:$KeystoreSecretPath" `
        --v1-signing-enabled true `
        --v2-signing-enabled true `
        --v3-signing-enabled true `
        --out $OutApkPath `
        $AlignedPath
    if ($LASTEXITCODE -ne 0) { throw "apksigner sign failed for $FlavorName" }
    if (Test-Path $AlignedPath) { Remove-Item -Path $AlignedPath -Force }

    Write-Host "=== Verifying $FlavorName ($OutApkPath) ==="
    & $ApkSignerBat verify --verbose --print-certs $OutApkPath
    if ($LASTEXITCODE -ne 0) { throw "apksigner verify failed for $FlavorName" }

    $BadgingOutput = & $Aapt2Exe dump badging $OutApkPath
    if ($LASTEXITCODE -ne 0) { throw "aapt2 dump badging failed for $FlavorName" }
    $BadgingOutput | Select-String -Pattern "^(package:|sdkVersion:|targetSdkVersion:|application-label:|launchable-activity:|  uses-feature)" | ForEach-Object { Write-Host $_.Line }

    $PermsOutput = & $Aapt2Exe dump permissions $OutApkPath
    $BlockedPerms = $PermsOutput | Select-String -Pattern "AD_ID|ACCESS_ADSERVICES|play-services-ads"
    if ($BlockedPerms) {
        throw "Forbidden ad-tracking permission found in $FlavorName APK: $($BlockedPerms -join ', ')"
    }

    if ($FlavorName -eq "amazon") {
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        $ForbiddenRegex = "a-ads\.com|play-services-ads|googlesyndication|doubleclick\.net|admob"
        $Hits = New-Object System.Collections.Generic.List[string]
        $Zip = [System.IO.Compression.ZipFile]::OpenRead($OutApkPath)
        try {
            foreach ($Entry in $Zip.Entries) {
                $Name = $Entry.FullName
                if ($Name -match '\.(dex|json|html|htm|js|mjs|xml)$') {
                    $Stream = $Entry.Open()
                    try {
                        $Ms = New-Object System.IO.MemoryStream
                        $Stream.CopyTo($Ms)
                        $Bytes = $Ms.ToArray()
                        $Text = [System.Text.Encoding]::ASCII.GetString($Bytes)
                        $StrictMatch = [System.Text.RegularExpressions.Regex]::Match($Text, $ForbiddenRegex, [System.Text.RegularExpressions.RegexOptions]::IgnoreCase)
                        if ($StrictMatch.Success) {
                            $Hits.Add("${Name}: matched '$($StrictMatch.Value)'")
                        }
                        if ($Name -eq "assets/www/monetization-config.json") {
                            $Utf8Text = [System.Text.Encoding]::UTF8.GetString($Bytes)
                            $CfgObj = $Utf8Text | ConvertFrom-Json
                            if ($CfgObj.aads_unit_id -and $CfgObj.aads_unit_id.Trim().Length -gt 0) {
                                $Hits.Add("${Name}: non-empty aads_unit_id '$($CfgObj.aads_unit_id)'")
                            }
                            if (-not $CfgObj.amazon_ad_free) {
                                $Hits.Add("${Name}: missing amazon_ad_free=true")
                            }
                        }
                    } finally {
                        $Stream.Dispose()
                    }
                }
            }
        } finally {
            $Zip.Dispose()
        }
        if ($Hits.Count -gt 0) {
            throw "Amazon ad-free APK policy gate FAILED:`n$($Hits -join "`n")"
        }
        Write-Host "Amazon ad-free binary/asset scan: PASS (0 ad-domain or ad-SDK hits)"
    }

    $ApkInfo = Get-Item $OutApkPath
    $SizeMb = [Math]::Round($ApkInfo.Length / 1MB, 2)
    Write-Host "Verified $FlavorName APK: $OutApkPath ($($ApkInfo.Length) bytes / $SizeMb MB)"
}

Write-Host "[4/5] Aligning and signing Direct + Amazon APKs (v1 + v2 + v3)..."
New-Item -ItemType Directory -Path $StoreReleaseDir -Force | Out-Null

$DirectUnsigned = Join-Path $AndroidDir "app\build\outputs\apk\direct\release\app-direct-release-unsigned.apk"
$AmazonUnsigned = Join-Path $AndroidDir "app\build\outputs\apk\amazon\release\app-amazon-release-unsigned.apk"

Sign-And-Verify-Flavor -FlavorName "direct" -UnsignedPath $DirectUnsigned -OutApkPath $DirectApkPath
Sign-And-Verify-Flavor -FlavorName "amazon" -UnsignedPath $AmazonUnsigned -OutApkPath $AmazonApkPath

Write-Host "[5/5] All v1.2.0 Release APKs built and verified successfully."
