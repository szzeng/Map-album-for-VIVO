param(
    [Parameter(Mandatory=$true)][ValidateSet('Prelude','Target','Position')][string]$Step,
    [string]$QueueFile,
    [int]$PreludeCount = 8,
    [int]$TargetIndex = -1,
    [ValidateSet('local','file')][string]$Keys = 'local',
    [string]$Adb = 'adb'
)
$ErrorActionPreference='Stop'
# QueueFile is private JSON: {"ids":[integer,...],"index":integer}. Do not commit it.
if ($Step -eq 'Position') {
    $xml = (& $Adb exec-out uiautomator dump /dev/tty) -join ''
    $match = [regex]::Match($xml, '第\d+个，共\d+个')
    if (!$match.Success) { throw 'No gallery position in accessibility tree.' }
    Write-Output $match.Value
    exit
}
if (!$QueueFile) { throw 'QueueFile is required.' }
$q=Get-Content -LiteralPath $QueueFile -Raw | ConvertFrom-Json
$ids=@($q.ids | ForEach-Object {[int]$_})
if ($ids.Count -lt 1 -or @($ids | Select-Object -Unique).Count -ne $ids.Count) { throw 'Queue must contain unique integer IDs.' }
if ($Step -eq 'Prelude') {
    if ($PreludeCount -lt 1 -or $PreludeCount -gt $ids.Count) { throw 'PreludeCount out of range.' }
    $ids=@($ids | Select-Object -First $PreludeCount)
    $index=0
} else {
    $index=if($TargetIndex -ge 0){$TargetIndex}else{[int]$q.index}
    if ($index -lt 0 -or $index -ge $ids.Count) { throw 'TargetIndex out of range.' }
}
$selected=$ids[$index]
$uri="content://media/external_primary/images/media/$selected"
$arguments=@('shell','am','start','--user','0','-a','android.intent.action.VIEW','-n','com.vivo.gallery/com.android.gallery3d.app.Gallery','-d',$uri,'-t','image/jpeg')
if($Keys -eq 'local') { $arguments+=@('--ez','local_file_custom_flag','true','--eial','local_file_custom_id_list',($ids -join ','),'--ei','local_file_custom_index',"$index") }
else { $arguments+=@('--ez','fileManager_Sort_Cateory','true','--eial','fileManager_sort_list_data_id',($ids -join ','),'--ei','fileManager_Sort_Cateory_List_Position',"$index") }
$arguments+=@('-f','1')
$result=& $Adb @arguments 2>&1
if ($LASTEXITCODE -ne 0 -or ($result -join "`n") -match 'Error|Warning') { throw 'Launch failed or was delivered to an existing top Activity; inspect device state.' }
Write-Output ("Launched {0}: queue={1}, index={2}, keys={3}." -f $Step,$ids.Count,$index,$Keys)
