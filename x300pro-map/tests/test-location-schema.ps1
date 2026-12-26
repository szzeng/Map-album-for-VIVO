$ErrorActionPreference = 'Stop'
$source = Get-Content -Raw (Join-Path (Split-Path -Parent $PSScriptRoot) 'app/src/main/java/org/example/map002probe/LocationIndexDatabase.java')
$createSource = $source.Substring(0,$source.IndexOf('@Override public void onUpgrade'))
$matchesFound = [regex]::Matches($createSource, 'db\.execSQL\("([^"\r\n]+)"\)')
if ($matchesFound.Count -ne 4) { throw 'Expected four schema statements' }
$schema = ($matchesFound | ForEach-Object { $_.Groups[1].Value + ';' }) -join "`n"
$sql = @"
$schema
INSERT INTO media_location(volume_name,media_type,media_id,gps_status,latitude,longitude,parser_version,last_seen_run) VALUES('external_primary',1,42,1,31.2,121.4,1,1);
INSERT INTO media_location(volume_name,media_type,media_id,gps_status,latitude,longitude,parser_version,last_seen_run) VALUES('external_primary',2,42,1,-33.5,-70.2,1,1);
INSERT OR REPLACE INTO media_location(volume_name,media_type,media_id,gps_status,parser_version,last_seen_run) VALUES('external_primary',1,42,2,1,1);
SELECT count(*) FROM media_location;
SELECT gps_status FROM media_location WHERE media_type=1;
SELECT count(*) FROM media_location WHERE media_type=2 AND media_id=42;
"@
$result = @($sql | sqlite3 ':memory:')
if ($LASTEXITCODE -ne 0 -or ($result -join ',') -ne '2,2,1') { throw "Schema identity test failed: $result" }
$bad = "$schema`nINSERT INTO media_location(volume_name,media_type,media_id,gps_status,latitude,longitude,parser_version,last_seen_run) VALUES('external_primary',1,1,1,91,20,1,1);"
$oldPreference = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
$bad | sqlite3 ':memory:' 2>$null | Out-Null
$badExit = $LASTEXITCODE
$ErrorActionPreference = $oldPreference
if ($badExit -eq 0) { throw 'Invalid coordinates accepted' }
$transaction = @"
$schema
BEGIN;
INSERT INTO media_location(volume_name,media_type,media_id,gps_status,latitude,longitude,parser_version,last_seen_run) VALUES('external_primary',1,1,1,31,121,1,1);
INSERT INTO media_location(volume_name,media_type,media_id,gps_status,latitude,longitude,parser_version,last_seen_run) VALUES('external_primary',1,2,1,91,121,1,1);
ROLLBACK;
SELECT count(*) FROM media_location;
"@
$ErrorActionPreference = 'Continue'
$rolledBack = @($transaction | sqlite3 ':memory:' 2>$null)
$transactionExit = $LASTEXITCODE
$ErrorActionPreference = $oldPreference
if ($transactionExit -eq 0 -or ($rolledBack -join ',') -ne '0') { throw 'Transaction rollback test failed' }
Write-Output 'Location schema tests passed'
