param(
    [string]$VersionName = "1.0.0",
    [int]$VersionCode = 1,
    [switch]$SkipSign,
    [string]$SdkRoot = "",
    [string]$JavaHome = ""
)

# Builds the Android APK without Gradle: aapt2 + javac + d8 + zipalign + apksigner.
$ErrorActionPreference = 'Stop'

$root    = Split-Path -Parent $MyInvocation.MyCommand.Path
$app     = Join-Path $root 'app\src\main'
$res     = Join-Path $app 'res'
$javaSrc = Join-Path $app 'java'
$work    = Join-Path $root 'build'
$gen     = Join-Path $work 'gen'
$classes = Join-Path $work 'classes'
$dex     = Join-Path $work 'dex'
$outDir  = Join-Path $root 'dist'

if (-not $SdkRoot) {
    if ($env:ANDROID_SDK_ROOT) { $SdkRoot = $env:ANDROID_SDK_ROOT }
    elseif ($env:ANDROID_HOME) { $SdkRoot = $env:ANDROID_HOME }
    else { $SdkRoot = Join-Path $env:LOCALAPPDATA 'MFTA\android\sdk' }
}
if (-not $JavaHome) {
    if ($env:JAVA_HOME) { $JavaHome = $env:JAVA_HOME }
    else { $JavaHome = 'C:\Program Files\DevEco Testing' }
}

$sdk = $SdkRoot
$btRoot = Join-Path $sdk 'build-tools'
$bt = (Get-ChildItem $btRoot -Directory -ErrorAction SilentlyContinue |
        Where-Object { Test-Path (Join-Path $_.FullName 'd8.bat') } |
        Sort-Object Name -Descending | Select-Object -First 1).FullName
$platRoot = Join-Path $sdk 'platforms'
$plateformDir = (Get-ChildItem $platRoot -Directory -ErrorAction SilentlyContinue |
        Where-Object { Test-Path (Join-Path $_.FullName 'android.jar') } |
        Sort-Object Name -Descending | Select-Object -First 1).FullName
if (-not $bt) { throw "No build-tools with d8 found under $btRoot" }
if (-not $plateformDir) { throw "No platform android.jar found under $platRoot" }
$androidJar = Join-Path $plateformDir 'android.jar'

$javaHome = $JavaHome

$aapt2    = Join-Path $bt 'aapt2.exe'
$d8       = Join-Path $bt 'd8.bat'
$zipalign = Join-Path $bt 'zipalign.exe'
$apksigner = Join-Path $bt 'apksigner.bat'
$javac    = Join-Path $javaHome 'bin\javac.exe'
$keytool  = Join-Path $javaHome 'bin\keytool.exe'
$jarTool  = Join-Path $javaHome 'bin\jar.exe'

foreach ($tool in @($aapt2, $d8, $zipalign, $apksigner, $androidJar, $javac, $keytool, $jarTool)) {
    if (-not (Test-Path $tool)) { throw "Missing toolchain file: $tool" }
}

$env:JAVA_HOME = $javaHome
$env:PATH = (Join-Path $javaHome 'bin') + ';' + $env:PATH
$env:ANDROID_HOME = $sdk

foreach ($dir in @($work, $gen, $classes, $dex, $outDir)) {
    New-Item -ItemType Directory -Path $dir -Force | Out-Null
}
Remove-Item (Join-Path $work '*') -Recurse -Force -ErrorAction SilentlyContinue
foreach ($dir in @($gen, $classes, $dex)) {
    New-Item -ItemType Directory -Path $dir -Force | Out-Null
}

Write-Host '=== [1/7] aapt2 compile resources ==='
$compiled = Join-Path $work 'compiled.zip'
& $aapt2 compile --dir $res -o $compiled
if ($LASTEXITCODE -ne 0) { throw 'aapt2 compile failed' }

Write-Host '=== [2/7] aapt2 link ==='
$unsigned = Join-Path $work 'unsigned.apk'
& $aapt2 link -o $unsigned -I $androidJar --manifest (Join-Path $app 'AndroidManifest.xml') `
    -R $compiled --java $gen `
    --min-sdk-version 24 --target-sdk-version 34 `
    --version-code $VersionCode --version-name $VersionName --auto-add-overlay
if ($LASTEXITCODE -ne 0) { throw 'aapt2 link failed' }

Write-Host '=== [3/7] javac ==='
$sources = New-Object System.Collections.Generic.List[string]
Get-ChildItem $javaSrc -Recurse -Filter *.java | ForEach-Object { $sources.Add($_.FullName) }
Get-ChildItem $gen -Recurse -Filter *.java | ForEach-Object { $sources.Add($_.FullName) }
$argFile = Join-Path $work 'sources.txt'
$sources | ForEach-Object { '"' + ($_ -replace '\\', '\\') + '"' } | Set-Content -Path $argFile -Encoding ASCII
& $javac --release 11 -encoding UTF-8 -nowarn -cp $androidJar -d $classes "@$argFile"
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }

Write-Host '=== [4/7] d8 ==='
$classJar = Join-Path $work 'classes.jar'
& $jarTool cf $classJar -C $classes .
if ($LASTEXITCODE -ne 0) { throw 'packaging classes.jar failed' }
& $d8 --release --min-api 24 --lib $androidJar --output $dex $classJar
if ($LASTEXITCODE -ne 0) { throw 'd8 failed' }

Write-Host '=== [5/7] package dex ==='
$appApk = Join-Path $work 'app.apk'
Copy-Item $unsigned $appApk -Force
& $jarTool uf $appApk -C $dex classes.dex
if ($LASTEXITCODE -ne 0) { throw 'packaging classes.dex failed' }

Write-Host '=== [6/7] zipalign ==='
$aligned = Join-Path $work 'aligned.apk'
& $zipalign -f 4 $appApk $aligned
if ($LASTEXITCODE -ne 0) { throw 'zipalign failed' }

$finalApk = Join-Path $outDir ("MFTA-Android-{0}.apk" -f $VersionName)
if ($SkipSign) {
    Copy-Item $aligned $finalApk -Force
} else {
    Write-Host '=== [7/7] sign ==='
    $ksDir = Join-Path $env:LOCALAPPDATA 'MFTA'
    New-Item -ItemType Directory -Path $ksDir -Force | Out-Null
    $ks = Join-Path $ksDir 'mfta-release.jks'
    if (-not (Test-Path $ks)) {
        & $keytool -genkeypair -keystore $ks -alias mfta -keyalg RSA -keysize 2048 `
            -validity 10000 -storepass mfta2026 -keypass mfta2026 `
            -dname "CN=My File Transfer Assistant, O=MFTA, C=CN"
        if ($LASTEXITCODE -ne 0) { throw 'keytool failed' }
    }
    & $apksigner sign --ks $ks --ks-pass pass:mfta2026 --key-pass pass:mfta2026 `
        --min-sdk-version 24 --out $finalApk $aligned
    if ($LASTEXITCODE -ne 0) { throw 'apksigner failed' }
    & $apksigner verify --print-certs $finalApk | Select-Object -First 4
}

$item = Get-Item $finalApk
Write-Host ''
Write-Host '=== BUILD SUCCESS ==='
Write-Host ("APK : {0}" -f $item.FullName)
Write-Host ("SIZE: {0:N0} bytes" -f $item.Length)