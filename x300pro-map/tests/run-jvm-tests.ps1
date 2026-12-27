param([switch]$Performance)
$ErrorActionPreference = 'Stop'
$project = Split-Path -Parent $PSScriptRoot
$repo = Split-Path -Parent $project
$out = Join-Path $env:TEMP 'x300-map-jvm-tests'
New-Item -ItemType Directory -Force -Path $out | Out-Null
$stubs = Get-ChildItem (Join-Path $PSScriptRoot 'jvm') -Recurse -Filter '*.java' | ForEach-Object FullName
$source = Join-Path $repo 'map002-provider-probe/src/org/example/map002probe'
& javac -encoding UTF-8 -d $out $stubs (Join-Path $source 'MapDataRepository.java') (Join-Path $source 'PrimitiveLocationSet.java') (Join-Path $source 'ViewportFilter.java') (Join-Path $source 'PhotoTimeline.java') (Join-Path $project 'app/src/main/java/org/example/map002probe/Iso6709LocationParser.java') (Join-Path $project 'app/src/main/java/io/github/szzeng/mapalbum/CoordinateAdapter.java') (Join-Path $project 'app/src/main/java/io/github/szzeng/mapalbum/MediaIdentity.java')
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& java -cp $out org.example.map002probe.RepositoryLifecycleTest
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& java -cp $out org.example.map002probe.Iso6709LocationParserTest
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& javac -encoding UTF-8 -d $out (Join-Path $PSScriptRoot 'router/org/example/map002probe/LocationIndexStore.java') (Join-Path $project 'app/src/main/java/org/example/map002probe/GpsResult.java') (Join-Path $project 'app/src/main/java/org/example/map002probe/GpsSourceRouter.java') (Join-Path $project 'app/src/main/java/org/example/map002probe/MediaSyncPolicy.java') (Join-Path $PSScriptRoot 'router/org/example/map002probe/GpsSourceRouterTest.java') (Join-Path $PSScriptRoot 'router/org/example/map002probe/MediaSyncPolicyTest.java')
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& java -cp $out org.example.map002probe.GpsSourceRouterTest
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& java -cp $out org.example.map002probe.MediaSyncPolicyTest
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& java -cp $out io.github.szzeng.mapalbum.CoordinateAdapterTest
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& javac -encoding UTF-8 -d $out (Join-Path $project 'app/src/main/java/io/github/szzeng/mapalbum/ScreenClusters.java') (Join-Path $PSScriptRoot 'io/github/szzeng/mapalbum/ScreenClustersTest.java')
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& java -cp $out io.github.szzeng.mapalbum.ScreenClustersTest
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& javac -encoding UTF-8 -d $out (Join-Path $project 'app/src/main/java/io/github/szzeng/mapalbum/ViewportBounds.java') (Join-Path $project 'app/src/main/java/io/github/szzeng/mapalbum/GeographicViewport.java') (Join-Path $PSScriptRoot 'io/github/szzeng/mapalbum/ViewportBoundsTest.java')
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& java -cp $out io.github.szzeng.mapalbum.ViewportBoundsTest
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& javac -encoding UTF-8 -d $out (Join-Path $project 'app/src/main/java/io/github/szzeng/mapalbum/PrivacyConsent.java') (Join-Path $PSScriptRoot 'io/github/szzeng/mapalbum/PrivacyConsentTest.java')
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& java -cp $out io.github.szzeng.mapalbum.PrivacyConsentTest
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& javac -encoding UTF-8 -d $out (Join-Path $project 'app/src/main/java/io/github/szzeng/mapalbum/MarkerCount.java') (Join-Path $PSScriptRoot 'io/github/szzeng/mapalbum/MarkerCountTest.java')
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& java -cp $out io.github.szzeng.mapalbum.MarkerCountTest
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& javac -encoding UTF-8 -d $out (Join-Path $project 'app/src/main/java/io/github/szzeng/mapalbum/MediaIdentity.java') (Join-Path $project 'app/src/main/java/io/github/szzeng/mapalbum/VideoIdentity.java') (Join-Path $PSScriptRoot 'io/github/szzeng/mapalbum/MediaIdentityTest.java')
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& java -cp $out io.github.szzeng.mapalbum.MediaIdentityTest
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& javac -encoding UTF-8 -d $out (Join-Path $project 'app/src/main/java/io/github/szzeng/mapalbum/MediaIdentity.java') (Join-Path $project 'app/src/main/java/io/github/szzeng/mapalbum/NativeGalleryQueue.java') (Join-Path $PSScriptRoot 'io/github/szzeng/mapalbum/NativeGalleryQueueTest.java')
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& java -cp $out io.github.szzeng.mapalbum.NativeGalleryQueueTest
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& javac -encoding UTF-8 -d $out (Join-Path $project 'app/src/main/java/io/github/szzeng/mapalbum/GalleryViewerPolicy.java') (Join-Path $PSScriptRoot 'io/github/szzeng/mapalbum/GalleryViewerPolicyTest.java')
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& java -cp $out io.github.szzeng.mapalbum.GalleryViewerPolicyTest
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& javac -encoding UTF-8 -d $out (Join-Path $project 'app/src/main/java/io/github/szzeng/mapalbum/GalleryReadGate.java') (Join-Path $PSScriptRoot 'io/github/szzeng/mapalbum/GalleryReadGateTest.java')
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& java -cp $out io.github.szzeng.mapalbum.GalleryReadGateTest
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
if ($Performance) {
    & javac -encoding UTF-8 -cp $out -d $out (Join-Path $PSScriptRoot 'bench/org/example/map002probe/WindowCopyBenchmark.java')
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    & java -Xmx1g -cp $out org.example.map002probe.WindowCopyBenchmark
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    & javac -encoding UTF-8 -d $out (Join-Path $project 'app/src/main/java/io/github/szzeng/mapalbum/ScreenClusters.java') (Join-Path $PSScriptRoot 'io/github/szzeng/mapalbum/ScreenClustersPerformanceTest.java')
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    & java -Xmx1g -cp $out io.github.szzeng.mapalbum.ScreenClustersPerformanceTest
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}
exit 0
