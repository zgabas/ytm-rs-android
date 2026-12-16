param(
    [string]$OutName = "ytm-rs-universal.apk",
    [string]$Abis = ""
)

$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $PSScriptRoot
$abiList = if ([string]::IsNullOrWhiteSpace($Abis)) {
    Get-ChildItem (Join-Path $root "jniLibs") -Directory | Sort-Object Name | Select-Object -ExpandProperty Name
} else {
    $Abis -split "," | ForEach-Object { $_.Trim() } | Where-Object { $_ }
}
$androidDir = $PSScriptRoot
$buildDir = Join-Path $androidDir "build"
New-Item -ItemType Directory -Path $buildDir -Force | Out-Null

$javaHome = "C:\Program Files\Microsoft\jdk-17.0.21.103-hotspot"
$env:JAVA_HOME = $javaHome
$androidHome = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "C:\Users\Gabas\AppData\Local\Android\Sdk" }
$ndk = Join-Path $androidHome "ndk\27.3.13750724"
$buildTools = Join-Path $androidHome "build-tools\35.0.1"
$platformJar = Join-Path $androidHome "platforms\android-35\android.jar"

$aapt2 = Join-Path $buildTools "aapt2.exe"
$d8 = Join-Path $buildTools "d8.bat"
$zipalign = Join-Path $buildTools "zipalign.exe"
$apksigner = Join-Path $buildTools "apksigner.bat"
$javac = Join-Path $javaHome "bin\javac.exe"
$keytool = Join-Path $javaHome "bin\keytool.exe"
$readelf = Join-Path $ndk "toolchains\llvm\prebuilt\windows-x86_64\bin\llvm-readelf.exe"
$sysrootLib = Join-Path $ndk "toolchains\llvm\prebuilt\windows-x86_64\sysroot\usr\lib"

$abiTriples = @{
    "arm64-v8a"   = "aarch64-linux-android"
    "armeabi-v7a" = "arm-linux-androideabi"
    "x86_64"      = "x86_64-linux-android"
    "x86"         = "i686-linux-android"
}

$resZip = Join-Path $buildDir "res.zip"
$genDir = Join-Path $buildDir "gen"
$classesDir = Join-Path $buildDir "classes"
$dexOutDir = Join-Path $buildDir "dex"
$unalignedApk = Join-Path $buildDir "unaligned.apk"
$alignedApk = Join-Path $buildDir "aligned.apk"
$outApk = Join-Path $androidDir $OutName

if (Test-Path $resZip) { Remove-Item $resZip -Force }
if (Test-Path $genDir) { Remove-Item $genDir -Recurse -Force }
if (Test-Path $classesDir) { Remove-Item $classesDir -Recurse -Force }
if (Test-Path $dexOutDir) { Remove-Item $dexOutDir -Recurse -Force }
if (Test-Path $unalignedApk) { Remove-Item $unalignedApk -Force }
if (Test-Path $alignedApk) { Remove-Item $alignedApk -Force }
New-Item -ItemType Directory -Path $genDir -Force | Out-Null
New-Item -ItemType Directory -Path $classesDir -Force | Out-Null
New-Item -ItemType Directory -Path $dexOutDir -Force | Out-Null

& $aapt2 compile --dir (Join-Path $androidDir "res") -o $resZip
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

& $aapt2 link -o $unalignedApk -I $platformJar --manifest (Join-Path $androidDir "AndroidManifest.xml") -R $resZip --java $genDir --auto-add-overlay
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

# Compile Java bridge, media service, R.java, and WebView login activity into classes.dex
$javaFiles = @()
$javaFiles += Get-ChildItem (Join-Path $androidDir "java") -Recurse -Filter "*.java" | Select-Object -ExpandProperty FullName
$javaFiles += Get-ChildItem $genDir -Recurse -Filter "*.java" | Select-Object -ExpandProperty FullName
$dexFile = $null
if ($javaFiles.Count -gt 0) {
    Write-Host "Compiling Java sources ($($javaFiles.Count) files)..."
    & $javac --release 11 -classpath $platformJar -d $classesDir $javaFiles
    if ($LASTEXITCODE -ne 0) { throw "javac failed" }

    $classFiles = Get-ChildItem $classesDir -Recurse -Filter "*.class" | Select-Object -ExpandProperty FullName
    Write-Host "Building classes.dex via d8..."
    & $d8 --lib $platformJar --min-api 26 --output $dexOutDir $classFiles
    if ($LASTEXITCODE -ne 0) { throw "d8 failed" }
    $dexFile = Join-Path $dexOutDir "classes.dex"
    if (-not (Test-Path $dexFile)) { throw "Missing classes.dex at $dexFile" }
}

Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open($unalignedApk, [System.IO.Compression.ZipArchiveMode]::Update)
try {
    if ($dexFile) {
        [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $dexFile, "classes.dex", [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
    }
    foreach ($abi in $abiList) {
        $soPath = Join-Path $root "jniLibs\$abi\libytm_rs.so"
        if (-not (Test-Path $soPath)) {
            throw "Missing compiled library for $abi`: $soPath"
        }
        Write-Host "Checking NEEDED shared libraries for $abi..."
        $needed = & $readelf -d $soPath | Select-String "NEEDED"
        $needed | ForEach-Object { Write-Host "  $_" }

        [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $soPath, "lib/$abi/libytm_rs.so", [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null

        if ($needed -match "libc\+\+_shared\.so") {
            $triple = $abiTriples[$abi]
            $libcxx = Join-Path $sysrootLib "$triple\libc++_shared.so"
            if (-not (Test-Path $libcxx)) { throw "Missing libc++_shared.so at $libcxx" }
            Write-Host "Bundling $abi/libc++_shared.so..."
            [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $libcxx, "lib/$abi/libc++_shared.so", [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
        }
    }
} finally {
    $zip.Dispose()
}

& $zipalign -f 4 $unalignedApk $alignedApk
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

$keystore = Join-Path $androidDir "debug.keystore"
if (-not (Test-Path $keystore)) {
    & $keytool -genkeypair -v -keystore $keystore -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
    if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
}

& $apksigner sign --ks $keystore --ks-pass pass:android --key-pass pass:android --out $outApk $alignedApk
if ($LASTEXITCODE -ne 0) { throw "apksigner sign failed" }

& $apksigner verify --print-certs $outApk
if ($LASTEXITCODE -ne 0) { throw "apksigner verify failed" }

Write-Host "APK created successfully: $outApk"
Get-Item $outApk | Select-Object FullName, Length
