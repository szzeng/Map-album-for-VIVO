param(
    [Parameter(Mandatory=$true)][string]$Serial,
    [int]$Samples = 4,
    [int]$IntervalSeconds = 10,
    [string]$Package = 'io.github.szzeng.mapalbum'
)
$ErrorActionPreference = 'Stop'
if ($Samples -lt 1 -or $IntervalSeconds -lt 1 -or $IntervalSeconds -gt 60) { throw 'Invalid sampling parameters' }
for ($index=0; $index -lt $Samples; $index++) {
    Write-Output "sample=$($index+1) time=$((Get-Date).ToString('o'))"
    $memory = & adb -s $Serial shell dumpsys meminfo $Package
    if ($LASTEXITCODE -ne 0) { throw 'meminfo failed' }
    if (-not ($memory | Select-String 'TOTAL PSS:')) { throw 'app process is not running' }
    $memory | Select-String 'Java Heap:|Native Heap:|TOTAL PSS:'
    & adb -s $Serial shell top -b -n 1 -o PID,CPU,RES,ARGS | Select-String $Package
    if ($LASTEXITCODE -ne 0) { throw 'top failed' }
    & adb -s $Serial shell dumpsys gfxinfo $Package | Select-String 'Total frames rendered:|^Janky frames:'
    if ($LASTEXITCODE -ne 0) { throw 'gfxinfo failed' }
    & adb -s $Serial shell dumpsys battery | Select-String '^  USB powered:|^  level:|^  temperature:'
    if ($LASTEXITCODE -ne 0) { throw 'battery failed' }
    if ($index+1 -lt $Samples) { Start-Sleep -Seconds $IntervalSeconds }
}
