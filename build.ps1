$ErrorActionPreference = "Stop"

$Root = Split-Path -Parent $MyInvocation.MyCommand.Path
$Sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:LOCALAPPDATA "Android\Sdk" }
$BuildTools = Join-Path $Sdk "build-tools\36.0.0"
$AndroidJar = Join-Path $Sdk "platforms\android-36\android.jar"

$Aapt2 = Join-Path $BuildTools "aapt2.exe"
$D8 = Join-Path $BuildTools "d8.bat"
$ZipAlign = Join-Path $BuildTools "zipalign.exe"
$ApkSigner = Join-Path $BuildTools "apksigner.bat"

foreach ($tool in @($Aapt2, $D8, $ZipAlign, $ApkSigner, $AndroidJar)) {
    if (-not (Test-Path $tool)) {
        throw "Required SDK tool/file not found: $tool"
    }
}

$BuildDir = Join-Path $Root "build"
$DistDir = Join-Path $Root "dist"
if (Test-Path $BuildDir) { Remove-Item -Recurse -Force $BuildDir }
New-Item -ItemType Directory -Force -Path $BuildDir, $DistDir | Out-Null

# Locate or create a debug keystore outside the repository
$Keystore = Join-Path $env:USERPROFILE ".android\debug.keystore"
if (-not (Test-Path $Keystore)) {
    New-Item -ItemType Directory -Force -Path (Split-Path -Parent $Keystore) | Out-Null
    & keytool -genkeypair -v -keystore $Keystore -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US" | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
}

function Invoke-Checked {
    param([string]$Label, [scriptblock]$Cmd)
    & $Cmd
    if ($LASTEXITCODE -ne 0) {
        throw "$Label failed with exit code $LASTEXITCODE"
    }
}

Write-Host "=== Building S23+ Destination Sender APK ==="
$SenderBuild = Join-Path $BuildDir "sender"
$SenderGen = Join-Path $SenderBuild "gen"
$SenderClasses = Join-Path $SenderBuild "classes"
$SenderDex = Join-Path $SenderBuild "dex"
New-Item -ItemType Directory -Force -Path $SenderGen, $SenderClasses, $SenderDex | Out-Null

$SenderResZip = Join-Path $SenderBuild "res.zip"
$SenderUnsigned = Join-Path $SenderBuild "sender-unsigned.apk"
$SenderDexed = Join-Path $SenderBuild "sender-dexed.apk"
$SenderAligned = Join-Path $SenderBuild "sender-aligned.apk"
$SenderSigned = Join-Path $DistDir "BtDestSender.apk"

Invoke-Checked "aapt2 compile sender" { & $Aapt2 compile --dir (Join-Path $Root "sender-app\res") -o $SenderResZip }
Invoke-Checked "aapt2 link sender" {
    & $Aapt2 link -I $AndroidJar --manifest (Join-Path $Root "sender-app\AndroidManifest.xml") --java $SenderGen -o $SenderUnsigned $SenderResZip
}

$SenderJavaFiles = @()
$SenderJavaFiles += Get-ChildItem -Path $SenderGen -Recurse -Filter "*.java" | Select-Object -ExpandProperty FullName
$SenderJavaFiles += Get-ChildItem -Path (Join-Path $Root "sender-app\src") -Recurse -Filter "*.java" | Select-Object -ExpandProperty FullName

Invoke-Checked "javac sender" {
    & javac --release 11 -encoding UTF-8 -Xlint:deprecation -cp $AndroidJar -d $SenderClasses $SenderJavaFiles
}

$SenderClassFiles = Get-ChildItem -Path $SenderClasses -Recurse -Filter "*.class" | Select-Object -ExpandProperty FullName
Invoke-Checked "d8 sender" {
    & $D8 --lib $AndroidJar --min-api 29 --output $SenderDex $SenderClassFiles
}

Copy-Item $SenderUnsigned $SenderDexed -Force
Invoke-Checked "inject sender classes.dex" {
    & python -c @"
import zipfile, os
apk = r'$SenderDexed'
dex_dir = r'$SenderDex'
with zipfile.ZipFile(apk, 'a', compression=zipfile.ZIP_DEFLATED) as z:
    for fn in sorted(os.listdir(dex_dir)):
        if fn.endswith('.dex'):
            z.write(os.path.join(dex_dir, fn), fn)
"@
}
Invoke-Checked "zipalign sender" { & $ZipAlign -p -f 4 $SenderDexed $SenderAligned }
Invoke-Checked "apksigner sender" {
    & $ApkSigner sign --ks $Keystore --ks-pass pass:android --key-pass pass:android --ks-key-alias androiddebugkey --out $SenderSigned $SenderAligned
}

Write-Host "=== DONE ==="
Get-Item $SenderSigned | Select-Object Name, Length, FullName