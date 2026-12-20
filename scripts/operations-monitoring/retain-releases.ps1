# Daily pull from the trusted deployment workstation. No stored credentials.
param([switch]$Preview)
$ErrorActionPreference = 'Stop'
$base = Join-Path $env:USERPROFILE 'antv-release-archives'
$remote = '/var/lib/antv-release-retention'
$options = @('-o','BatchMode=yes','-o','StrictHostKeyChecking=yes','-o','ConnectTimeout=12')
$runner = '/usr/bin/ionice -c3 /usr/bin/nice -n 19 /usr/bin/python3 -I /usr/local/sbin/antv-release-retention.py'
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$log = Join-Path $base "$stamp.jsonl"
function Invoke-Retention([string]$operation) {
    $lines = & "$env:SystemRoot\System32\OpenSSH\ssh.exe" @options antv-prod "$runner $operation"
    $code = $LASTEXITCODE
    $lines | Out-File -FilePath $log -Encoding utf8 -Append
    if ($code -ne 0) { throw "Remote retention stopped: $code" }
    return @($lines | Where-Object { $_ -like '{*' } | ForEach-Object { $_ | ConvertFrom-Json })[-1]
}
if ($Preview) {
    $p = Invoke-Retention 'plan'
    Write-Output "$($p.event): keep=$($p.keep.Count) retire=$($p.candidates.Count) plan=$($p.plan)"
    exit 0
}
$verified = Invoke-Retention 'prepare'
if ($verified.event -eq 'nothing-to-do') { exit 0 }
if ($verified.event -ne 'verified' -or $verified.plan -cnotmatch '^[0-9a-f]{64}$' -or
    $verified.sha256 -cnotmatch '^[0-9a-f]{64}$' -or
    $verified.archive -cnotin @('initial.tar.zst', "$($verified.plan).tar.zst")) {
    throw 'Invalid archive receipt'
}
$local = Join-Path $base ($verified.sha256 + '.tar.zst')
if (-not (Test-Path -LiteralPath $local)) {
    $partial = "$local.$stamp.partial"
    & "$env:SystemRoot\System32\OpenSSH\scp.exe" -q @options "antv-prod:$remote/$($verified.archive)" $partial
    if ($LASTEXITCODE -ne 0 -or (Get-FileHash -LiteralPath $partial).Hash -ne $verified.sha256) {
        throw 'Failed to transfer or verify release archive'
    }
    Rename-Item -LiteralPath $partial -NewName ([IO.Path]::GetFileName($local))
}
if ((Get-FileHash -LiteralPath $local).Hash -ne $verified.sha256) { throw 'Archive mismatch' }
$token = $verified.plan + ':' + $verified.sha256
"{`"ack`":`"$token`"}" | Out-File -FilePath $log -Encoding utf8 -Append
$result = Invoke-Retention "apply $token"
if ($result.event -ne 'complete') { throw 'Unconfirmed result: check audit.jsonl' }
