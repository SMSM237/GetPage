param(
    [ValidateSet('dashboard', 'samples')][string]$Module = 'dashboard',
    [string]$SdkDir = $env:ANDROID_HOME,
    [string]$BuildToolsVersion = '37.0.0',
    [string]$Platform = 'android-36',
    [string]$BuildDir = (Join-Path $PSScriptRoot 'build'),
    [string]$OutputApk
)

$ErrorActionPreference = 'Stop'
$moduleDir = Join-Path $PSScriptRoot $Module
if (-not $OutputApk) {
    $fileName = if ($Module -eq 'samples') { 'WidgetLab-TestWidget.apk' } else { 'GetPage.apk' }
    $OutputApk = Join-Path $PSScriptRoot $fileName
}
if (-not $SdkDir) { $SdkDir = $env:ANDROID_SDK_ROOT }
if (-not $SdkDir) { throw 'Set ANDROID_HOME or pass -SdkDir.' }

function Invoke-BuildTool {
    param(
        [string]$Executable, [string[]]$ToolArguments)
    & $Executable @ToolArguments
    if ($LASTEXITCODE -ne 0) {
        throw "$(Split-Path -Leaf $Executable) exited with code $LASTEXITCODE."
    }
}

$toolDir = Join-Path $SdkDir "build-tools\$BuildToolsVersion"
$androidJar = Join-Path $SdkDir "platforms\$Platform\android.jar"
$aapt2 = Join-Path $toolDir 'aapt2.exe'
$d8 = Join-Path $toolDir 'd8.bat'
$zipalign = Join-Path $toolDir 'zipalign.exe'
$apksigner = Join-Path $toolDir 'apksigner.bat'
foreach ($required in @($androidJar, $aapt2, $d8, $zipalign, $apksigner)) {
    if (-not (Test-Path -LiteralPath $required -PathType Leaf)) { throw "Missing $required" }
}
$javac = (Get-Command javac -ErrorAction Stop).Source
$jar = (Get-Command jar -ErrorAction Stop).Source
$keytool = (Get-Command keytool -ErrorAction Stop).Source

# A fresh intermediate directory keeps deleted classes out of subsequent builds.
New-Item -ItemType Directory -Path $BuildDir -Force | Out-Null
$intermediates = Join-Path $BuildDir ([guid]::NewGuid().ToString('N'))
$generated = Join-Path $intermediates 'generated'
$classes = Join-Path $intermediates 'classes'
$dexDir = Join-Path $intermediates 'dex'
New-Item -ItemType Directory -Path @($generated, $classes, $dexDir) -Force | Out-Null
$compiledResources = Join-Path $intermediates 'resources.zip'
$resourceApk = Join-Path $intermediates 'with-resources.apk'
$alignedApk = Join-Path $intermediates 'aligned.apk'
$classesJar = Join-Path $intermediates 'classes.jar'

Invoke-BuildTool $aapt2 @('compile', '--dir', (Join-Path $moduleDir 'res'), '-o', $compiledResources)
$assetArgs = @()
if (Test-Path -LiteralPath (Join-Path $moduleDir 'assets')) { $assetArgs = @('-A', (Join-Path $moduleDir 'assets')) }
Invoke-BuildTool $aapt2 (@('link', '-I', $androidJar, '--min-sdk-version', '31', '--target-sdk-version', '36', '--manifest',
    (Join-Path $moduleDir 'AndroidManifest.xml'), '--java', $generated, '-o', $resourceApk) + $assetArgs + @($compiledResources))

$sources = @(Get-ChildItem -LiteralPath @((Join-Path $moduleDir 'src'), $generated) -Recurse -Filter '*.java' -File)
$sourcePaths = @($sources | ForEach-Object { $_.FullName })
Invoke-BuildTool $javac (@('-encoding', 'UTF-8', '--release', '8', '-classpath', $androidJar, '-d', $classes) + $sourcePaths)
Invoke-BuildTool $jar @('cf', $classesJar, '-C', $classes, '.')
Invoke-BuildTool $d8 @('--min-api', '31', '--lib', $androidJar, '--output', $dexDir, $classesJar)

Add-Type -AssemblyName System.IO.Compression.FileSystem
$apkZip = [System.IO.Compression.ZipFile]::Open($resourceApk, [System.IO.Compression.ZipArchiveMode]::Update)
try {
    [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
        $apkZip, (Join-Path $dexDir 'classes.dex'), 'classes.dex') | Out-Null
} finally {
    $apkZip.Dispose()
}
Invoke-BuildTool $zipalign @('-f', '4', $resourceApk, $alignedApk)

# This local key is for sideloaded test builds only. It is not part of the source archive.
$keystore = Join-Path $BuildDir 'widget-lab-test.p12'
if (-not (Test-Path -LiteralPath $keystore -PathType Leaf)) {
    Invoke-BuildTool $keytool @('-genkeypair', '-keystore', $keystore, '-storetype', 'PKCS12',
        '-alias', 'widget-lab-test', '-storepass', 'android', '-keypass', 'android',
        '-keyalg', 'RSA', '-keysize', '2048', '-validity', '3650', '-dname', 'CN=Widget Lab Local Test')
}

$absoluteOutput = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutputApk)
New-Item -ItemType Directory -Path (Split-Path -Parent $absoluteOutput) -Force | Out-Null
Invoke-BuildTool $apksigner @('sign', '--ks', $keystore, '--ks-key-alias', 'widget-lab-test',
    '--ks-pass', 'pass:android',  '--v4-signing-enabled', 'false', '--out', $absoluteOutput, $alignedApk)
Invoke-BuildTool $apksigner @('verify', '--verbose', '--print-certs', $absoluteOutput)
Invoke-BuildTool $zipalign @('-c', '4', $absoluteOutput)
Get-Item -LiteralPath $absoluteOutput



