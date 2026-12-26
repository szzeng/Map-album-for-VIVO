param([string]$Sdk = "$env:TEMP\native-sdk")
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$buildRoot = Join-Path $root 'build'
$build = Join-Path $buildRoot ([guid]::NewGuid().ToString('N'))
$tools = Join-Path $Sdk 'build-tools\34.0.0'
$androidJar = Join-Path $Sdk 'platforms\android-34\android.jar'
New-Item -ItemType Directory -Force -Path "$build\classes", "$build\dex", "$build\aar" | Out-Null
function Check-Exit { if ($LASTEXITCODE -ne 0) { throw "Build command failed: $LASTEXITCODE" } }
$aar = Join-Path $buildRoot 'exifinterface-1.4.1.aar'
if (!(Test-Path $aar)) { & curl.exe -fL --retry 3 -o $aar 'https://dl.google.com/dl/android/maven2/androidx/exifinterface/exifinterface/1.4.1/exifinterface-1.4.1.aar'; Check-Exit }
$javaBin = Split-Path (Get-Command java.exe).Source
Push-Location "$build\aar"
try { & (Join-Path $javaBin 'jar.exe') xf $aar classes.jar; Check-Exit } finally { Pop-Location }
$dependency = "$build\aar\classes.jar"
& "$tools\aapt2.exe" link --manifest "$root\AndroidManifest.xml" -I $androidJar -o "$build\unsigned.apk"; Check-Exit
$sources = @(Get-ChildItem "$root\src" -Recurse -Filter *.java | ForEach-Object FullName)
& javac -encoding UTF-8 --release 8 -classpath "$androidJar;$dependency" -d "$build\classes" $sources; Check-Exit
& (Join-Path $javaBin 'jar.exe') cf "$build\classes.jar" -C "$build\classes" .; Check-Exit
$r8 = Join-Path $buildRoot 'r8.jar'
if (!(Test-Path $r8)) { & curl.exe -fL --retry 3 -o $r8 'https://dl.google.com/dl/android/maven2/com/android/tools/r8/8.6.17/r8-8.6.17.jar'; Check-Exit }
& java -cp $r8 com.android.tools.r8.R8 --release --pg-conf "$root\r8-rules.pro" --lib $androidJar --min-api 30 --output "$build\dex" "$build\classes.jar" $dependency; Check-Exit
Push-Location "$build\dex"
try { & "$tools\aapt.exe" add "$build\unsigned.apk" classes.dex; Check-Exit } finally { Pop-Location }
& "$tools\zipalign.exe" -f 4 "$build\unsigned.apk" "$build\aligned.apk"; Check-Exit
$key = Join-Path $buildRoot 'bench.keystore'
if (!(Test-Path $key)) { & (Join-Path $javaBin 'keytool.exe') -genkeypair -keystore $key -storepass android -keypass android -alias bench -dname 'CN=MAP009 local benchmark' -keyalg RSA -validity 3650; Check-Exit }
& "$tools\apksigner.bat" sign --ks $key --ks-pass pass:android --key-pass pass:android --out "$buildRoot\exif-bench.apk" "$build\aligned.apk"; Check-Exit
& "$tools\apksigner.bat" verify --verbose "$buildRoot\exif-bench.apk"; Check-Exit
Write-Output "Built $buildRoot\exif-bench.apk"
