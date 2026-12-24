param([string]$SdkDir = $env:ANDROID_HOME)
$ErrorActionPreference = 'Stop'
if (-not $SdkDir) { $SdkDir = $env:ANDROID_SDK_ROOT }
$jar = Join-Path $SdkDir 'platforms/android-36/android.jar'
$project = Split-Path $PSScriptRoot -Parent
$source = Join-Path $project 'dashboard/src/dev/widgetlab/dashboard'
$out = Join-Path $project 'build/tests'
New-Item -ItemType Directory -Path $out -Force | Out-Null
& javac --release 17 -encoding UTF-8 -classpath $jar -d $out "$source/WidgetLayoutState.java" "$source/GridGeometry.java" "$source/HomeWidth.java" "$source/MonthGridFit.java" "$source/MonthEventLayout.java" "$source/MotionLimits.java" "$PSScriptRoot/LayoutRegression.java" "$PSScriptRoot/MonthGridRegression.java" "$PSScriptRoot/MotionRegression.java"
if ($LASTEXITCODE -ne 0) { throw 'Compilation failed.' }
& java -classpath "$out;$jar" dev.widgetlab.dashboard.LayoutRegression
if ($LASTEXITCODE -ne 0) { throw 'Layout regression failed.' }
& java -classpath "$out;$jar" dev.widgetlab.dashboard.MonthGridRegression
if ($LASTEXITCODE -ne 0) { throw 'Month grid regression failed.' }
& java -classpath "$out;$jar" dev.widgetlab.dashboard.MotionRegression
if ($LASTEXITCODE -ne 0) { throw 'Motion regression failed.' }
