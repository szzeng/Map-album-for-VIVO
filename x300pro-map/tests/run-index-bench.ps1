param([string]$Baseline = '502f022')
$ErrorActionPreference = 'Stop'
$project = Split-Path -Parent $PSScriptRoot
$repo = Split-Path -Parent $project
$benchRoot = Join-Path $env:TEMP 'map011-index-bench'
$baselineDir = Join-Path $benchRoot 'baseline'
$currentDir = Join-Path $benchRoot 'current'
New-Item -ItemType Directory -Force -Path $baselineDir,$currentDir | Out-Null
$baselineFile = Join-Path $baselineDir 'PrimitiveLocationSet.java'
$content = & git -C $repo show "${Baseline}:map002-provider-probe/src/org/example/map002probe/PrimitiveLocationSet.java"
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
[IO.File]::WriteAllLines($baselineFile,$content,[Text.UTF8Encoding]::new($false))
$stub = Join-Path $PSScriptRoot 'jvm/android/os'
$filter = Join-Path $repo 'map002-provider-probe/src/org/example/map002probe/ViewportFilter.java'
$bench = Join-Path $PSScriptRoot 'bench/org/example/map002probe/IndexAllocationBenchmark.java'
$current = Join-Path $repo 'map002-provider-probe/src/org/example/map002probe/PrimitiveLocationSet.java'
foreach($entry in @(@('baseline',$baselineFile,$baselineDir),@('current',$current,$currentDir))){
    & javac -encoding UTF-8 -d $entry[2] (Join-Path $stub 'CancellationSignal.java') (Join-Path $stub 'OperationCanceledException.java') $filter $entry[1] $bench
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    Write-Output "$($entry[0]):"
    & java -Xms128m -Xmx512m -cp $entry[2] org.example.map002probe.IndexAllocationBenchmark
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}
