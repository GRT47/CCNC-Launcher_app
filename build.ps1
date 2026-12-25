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

function Write-Utf8Lf {
    param([string]$Src, [string]$Dst)
    $parent = Split-Path -Parent $Dst
    if (-not (Test-Path $parent)) { New-Item -ItemType Directory -Force -Path $parent | Out-Null }
    $content = [System.IO.File]::ReadAllText($Src, [System.Text.Encoding]::UTF8)
    $content = $content -replace "`r`n", "`n" -replace "`r", "`n"
    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    [System.IO.File]::WriteAllText($Dst, $content, $utf8NoBom)
}

Write-Host "=== 1. Building Bluetooth RRO overlay APK ==="
$OverlayBuild = Join-Path $BuildDir "overlay"
New-Item -ItemType Directory -Force -Path $OverlayBuild | Out-Null
$OverlayResZip = Join-Path $OverlayBuild "res.zip"
$OverlayUnsigned = Join-Path $OverlayBuild "overlay-unsigned.apk"
$OverlayAligned = Join-Path $OverlayBuild "overlay-aligned.apk"
$OverlaySigned = Join-Path $OverlayBuild "BtHeadunitOverlay.apk"

Invoke-Checked "aapt2 compile overlay" { & $Aapt2 compile --dir (Join-Path $Root "overlay\res") -o $OverlayResZip }
Invoke-Checked "aapt2 link overlay" {
    & $Aapt2 link -I $AndroidJar --manifest (Join-Path $Root "overlay\AndroidManifest.xml") -o $OverlayUnsigned $OverlayResZip
}
Invoke-Checked "zipalign overlay" { & $ZipAlign -p -f 4 $OverlayUnsigned $OverlayAligned }
Invoke-Checked "apksigner overlay" {
    & $ApkSigner sign --ks $Keystore --ks-pass pass:android --key-pass pass:android --ks-key-alias androiddebugkey --out $OverlaySigned $OverlayAligned
}

Write-Host "=== 1b. Building SystemUI RRO overlay APK ==="
$SysUiOverlayBuild = Join-Path $BuildDir "sysui-overlay"
New-Item -ItemType Directory -Force -Path $SysUiOverlayBuild | Out-Null
$SysUiOverlayResZip = Join-Path $SysUiOverlayBuild "res.zip"
$SysUiOverlayUnsigned = Join-Path $SysUiOverlayBuild "overlay-unsigned.apk"
$SysUiOverlayAligned = Join-Path $SysUiOverlayBuild "overlay-aligned.apk"
$SysUiOverlaySigned = Join-Path $SysUiOverlayBuild "BtSystemUiOverlay.apk"

Invoke-Checked "aapt2 compile sysui overlay" { & $Aapt2 compile --dir (Join-Path $Root "sysui-overlay\res") -o $SysUiOverlayResZip }
Invoke-Checked "aapt2 link sysui overlay" {
    & $Aapt2 link -I $AndroidJar --manifest (Join-Path $Root "sysui-overlay\AndroidManifest.xml") -o $SysUiOverlayUnsigned $SysUiOverlayResZip
}
Invoke-Checked "zipalign sysui overlay" { & $ZipAlign -p -f 4 $SysUiOverlayUnsigned $SysUiOverlayAligned }
Invoke-Checked "apksigner sysui overlay" {
    & $ApkSigner sign --ks $Keystore --ks-pass pass:android --key-pass pass:android --ks-key-alias androiddebugkey --out $SysUiOverlaySigned $SysUiOverlayAligned
}

Write-Host "=== 2. Building standalone Head Unit APK ==="
$AppBuild = Join-Path $BuildDir "app"
$AppGen = Join-Path $AppBuild "gen"
$AppClasses = Join-Path $AppBuild "classes"
$AppDex = Join-Path $AppBuild "dex"
New-Item -ItemType Directory -Force -Path $AppGen, $AppClasses, $AppDex | Out-Null

$AppResZip = Join-Path $AppBuild "res.zip"
$AppUnsigned = Join-Path $AppBuild "app-unsigned.apk"
$AppDexed = Join-Path $AppBuild "app-dexed.apk"
$AppAligned = Join-Path $AppBuild "app-aligned.apk"
$AppSigned = Join-Path $DistDir "BtHeadunit.apk"

Invoke-Checked "aapt2 compile app" { & $Aapt2 compile --dir (Join-Path $Root "headunit-app\res") -o $AppResZip }
Invoke-Checked "aapt2 link app" {
    & $Aapt2 link -I $AndroidJar --manifest (Join-Path $Root "headunit-app\AndroidManifest.xml") -A (Join-Path $Root "headunit-app\assets") --java $AppGen -o $AppUnsigned $AppResZip
}

# Compile minimal Xposed API stubs as compile-only classpath (NOT bundled into classes.dex)
$XposedStubClasses = Join-Path $BuildDir "xposed-stub-classes"
$XposedStubJar = Join-Path $BuildDir "xposed-stub.jar"
New-Item -ItemType Directory -Force -Path $XposedStubClasses | Out-Null
$XposedStubFiles = Get-ChildItem -Path (Join-Path $Root "xposed-stub") -Recurse -Filter "*.java" | Select-Object -ExpandProperty FullName
Invoke-Checked "javac xposed-stub" {
    & javac --release 11 -encoding UTF-8 -cp $AndroidJar -d $XposedStubClasses $XposedStubFiles
}
Invoke-Checked "jar xposed-stub" {
    & jar cf $XposedStubJar -C $XposedStubClasses .
}

$JavaFiles = @()
$JavaFiles += Get-ChildItem -Path $AppGen -Recurse -Filter "*.java" | Select-Object -ExpandProperty FullName
$JavaFiles += Get-ChildItem -Path (Join-Path $Root "headunit-app\src") -Recurse -Filter "*.java" | Select-Object -ExpandProperty FullName

Invoke-Checked "javac app" {
    & javac --release 11 -encoding UTF-8 -Xlint:deprecation -cp "$AndroidJar;$XposedStubJar" -d $AppClasses $JavaFiles
}

$AppClassesJar = Join-Path $AppBuild "app-classes.jar"
Invoke-Checked "jar app classes" {
    & jar cf $AppClassesJar -C $AppClasses .
}
Invoke-Checked "d8 app" {
    & $D8 --lib $AndroidJar --min-api 31 --output $AppDex $AppClassesJar
}

Copy-Item $AppUnsigned $AppDexed -Force
Invoke-Checked "inject classes.dex" {
    & python -c @"
import zipfile, os
apk = r'$AppDexed'
dex_dir = r'$AppDex'
with zipfile.ZipFile(apk, 'a', compression=zipfile.ZIP_DEFLATED) as z:
    for fn in sorted(os.listdir(dex_dir)):
        if fn.endswith('.dex'):
            z.write(os.path.join(dex_dir, fn), fn)
"@
}
Invoke-Checked "zipalign app" { & $ZipAlign -p -f 4 $AppDexed $AppAligned }
Invoke-Checked "apksigner app" {
    & $ApkSigner sign --ks $Keystore --ks-pass pass:android --key-pass pass:android --ks-key-alias androiddebugkey --out $AppSigned $AppAligned
}

Write-Host "=== 3. Packaging Magisk module ZIP (LF normalized) ==="
$ModStage = Join-Path $BuildDir "magisk-stage"
$ModZip = Join-Path $DistDir "bt-headunit-magisk.zip"
$ModSrc = Join-Path $Root "magisk-module"

Get-ChildItem -Path $ModSrc -Recurse -File | ForEach-Object {
    $rel = $_.FullName.Substring($ModSrc.Length).TrimStart('\', '/')
    $dst = Join-Path $ModStage $rel
    if ($_.Extension -in @(".sh", ".prop", ".xml") -or $_.Name -in @("updater-script", "update-binary")) {
        Write-Utf8Lf -Src $_.FullName -Dst $dst
    } else {
        $parent = Split-Path -Parent $dst
        if (-not (Test-Path $parent)) { New-Item -ItemType Directory -Force -Path $parent | Out-Null }
        Copy-Item $_.FullName $dst -Force
    }
}

$OverlayDstDir = Join-Path $ModStage "system\product\overlay\BtHeadunitOverlay"
New-Item -ItemType Directory -Force -Path $OverlayDstDir | Out-Null
Copy-Item $OverlaySigned (Join-Path $OverlayDstDir "BtHeadunitOverlay.apk") -Force

$SysUiOverlayDstDir = Join-Path $ModStage "system\product\overlay\BtSystemUiOverlay"
New-Item -ItemType Directory -Force -Path $SysUiOverlayDstDir | Out-Null
Copy-Item $SysUiOverlaySigned (Join-Path $SysUiOverlayDstDir "BtSystemUiOverlay.apk") -Force

if (Test-Path $ModZip) { Remove-Item -Force $ModZip }
Invoke-Checked "create Magisk zip" {
    & python -c @"
import os, zipfile, stat
stage = r'$ModStage'
out = r'$ModZip'
exec_names = {'post-fs-data.sh', 'service.sh', 'set-codec.sh', 'uninstall.sh', 'prepare-hfp.sh', 'update-binary'}
with zipfile.ZipFile(out, 'w', compression=zipfile.ZIP_DEFLATED) as z:
    for root, dirs, files in os.walk(stage):
        dirs.sort()
        for fn in sorted(files):
            full = os.path.join(root, fn)
            arc = os.path.relpath(full, stage).replace('\\\\', '/').replace('\\', '/')
            zi = zipfile.ZipInfo(arc)
            zi.date_time = (2026, 1, 1, 0, 0, 0)
            zi.compress_type = zipfile.ZIP_DEFLATED
            mode = 0o755 if fn in exec_names else 0o644
            zi.external_attr = (stat.S_IFREG | mode) << 16
            with open(full, 'rb') as f:
                z.writestr(zi, f.read())
"@
}

if (Test-Path (Join-Path $Root "sender-app")) {
Write-Host "=== 4. Building S23+ Destination Sender APK ==="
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

}
Write-Host "=== DONE ==="
$outputs = @($AppSigned, $ModZip); if ($SenderSigned -and (Test-Path $SenderSigned)) { $outputs += $SenderSigned }; Get-Item $outputs | Select-Object Name, Length, FullName
