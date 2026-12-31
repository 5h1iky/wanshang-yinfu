# Local release APK verification and SHA-256 / certificate fingerprint generator.
# Usage:
#   powershell -ExecutionPolicy Bypass -File scripts/release-verify.ps1 -ApkPath app/build/outputs/apk/webview/release/wanshang-yinfu-v0.9.6fix1-webview-release.apk
param(
    [Parameter(Mandatory = $true)]
    [string]$ApkPath,

    [string]$ExpectedCertSha256 = 'a08f4e77d439570b6713e4943711339fce8305d45541c0d1f18c0c2d62c9687f',

    [string]$OutFile = ''
)

$ErrorActionPreference = 'Stop'

if (-not (Test-Path $ApkPath)) {
    throw "APK not found: $ApkPath"
}

$resolvedApk = (Resolve-Path $ApkPath).Path
$apkName = Split-Path $resolvedApk -Leaf
$apkDir = Split-Path $resolvedApk -Parent
if ([string]::IsNullOrWhiteSpace($OutFile)) {
    $OutFile = Join-Path $apkDir 'SHA256SUMS.txt'
}

# 1. Verify zero .so files for webview release packages
if ($apkName -like '*-webview-*') {
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [System.IO.Compression.ZipFile]::OpenRead($resolvedApk)
    try {
        $soEntries = $zip.Entries | Where-Object { $_.FullName -like '*.so' }
        if ($soEntries) {
            throw "WebView release APK contains unexpected native libraries: $($soEntries.FullName -join ', ')"
        }
    } finally {
        $zip.Dispose()
    }
    Write-Output '[OK] Zero native .so libraries in webview APK'
}

# 2. Compute APK SHA-256
$apkHash = (Get-FileHash -Path $resolvedApk -Algorithm SHA256).Hash.ToLowerInvariant()
Write-Output "[OK] APK SHA-256: $apkHash  $apkName"

# 3. Verify APK signature & certificate SHA-256 via apksigner
$sdkCandidates = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, 'E:\sdk', "$env:LOCALAPPDATA\Android\Sdk") | Where-Object { $_ -and (Test-Path $_) }
$apksigner = $null
foreach ($sdk in $sdkCandidates) {
    $found = Get-ChildItem -Path (Join-Path $sdk 'build-tools') -Recurse -Filter 'apksigner.bat' -ErrorAction SilentlyContinue |
        Sort-Object FullName -Descending | Select-Object -First 1
    if ($found) { $apksigner = $found.FullName; break }
}
if (-not $apksigner) {
    throw 'apksigner.bat not found. Set ANDROID_HOME or ANDROID_SDK_ROOT.'
}

$verifyOut = & $apksigner verify --print-certs $resolvedApk 2>&1
if ($LASTEXITCODE -ne 0) {
    throw "apksigner verification failed:`n$($verifyOut -join "`n")"
}
$shaLine = $verifyOut | Where-Object { $_ -match 'Signer #1 certificate SHA-256 digest:' } | Select-Object -First 1
if (-not $shaLine) {
    throw 'Failed to extract Signer #1 certificate SHA-256 digest.'
}
$certSha256 = ($shaLine -replace '.*digest:\s*', '').Trim().ToLowerInvariant()
Write-Output "[OK] Cert SHA-256: $certSha256"

if ($ExpectedCertSha256 -and ($certSha256 -ne $ExpectedCertSha256.ToLowerInvariant())) {
    throw "Certificate SHA-256 mismatch! Expected=$ExpectedCertSha256 Actual=$certSha256"
}

$formattedCert = (($certSha256.ToUpperInvariant() -split '(..)') | Where-Object { $_ }) -join ':'
$summary = @(
    "$apkHash  $apkName"
    ""
    "# Signing Certificate SHA-256"
    "# $formattedCert"
)
[System.IO.File]::WriteAllLines($OutFile, $summary, (New-Object System.Text.UTF8Encoding($false)))
Write-Output "[OK] Wrote checksums to $OutFile"
