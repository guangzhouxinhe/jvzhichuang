$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$work = Join-Path $root '.temp/image-cancel'
New-Item -ItemType Directory -Force "$work/baseline-src", "$work/baseline", "$work/live", "$work/candidate" | Out-Null
$jar = Join-Path $work 'live.jar'
scp -i C:/Users/Administrator/Desktop/xinhe.pem -o IdentitiesOnly=yes -o BatchMode=yes root@106.52.2.124:/opt/antv/current/backend/ant-short-tv-backend-0.1.0-SNAPSHOT.jar $jar | Out-Null
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::OpenRead($jar)
try {
    foreach ($entry in $zip.Entries) {
        if ($entry.FullName.StartsWith('BOOT-INF/classes/') -or $entry.FullName.StartsWith('BOOT-INF/lib/')) {
            if ($entry.FullName.EndsWith('/')) { continue }
            $target = Join-Path "$work/live" $entry.FullName
            New-Item -ItemType Directory -Force (Split-Path $target -Parent) | Out-Null
            [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $target, $true)
        }
    }
} finally { $zip.Dispose() }

$files = @('aiimage/AiImageTaskService', 'aiimage/AiImageExecutionHandler')
foreach ($file in $files) {
    $source = Get-Content "$root/backend/src/main/java/com/antshorttv/$file.java" -Raw
    if ($file.EndsWith('AiImageTaskService')) {
        $source = [regex]::Replace($source, '(?s)        boolean failed = AiImageTaskStatus\.FAILED\.name\(\)\.equals\(task\.getStatus\(\)\);.*?        operationLogService\.record\(context\.userId\(\), tenantId, "CANCEL_AI_IMAGE_TASK", task\.getId\(\), OperationResult\.SUCCESS, servletRequest\);', @'
        if (!AiImageTaskStatus.isInProgress(task.getStatus())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "当前任务状态不可取消。");
        }
        AiExecutionTaskEntity execution = executionService.requireTask(task.getExecutionId());
        var cancellation = executionService.cancelWithDisposition(execution.id);
        execution = cancellation.task();
        settleCancellation(execution, cancellation.beforeProviderCall(), "cancel");
        task.setStatus(AiImageTaskStatus.CANCELED.name());
        task.setCompletedAt(LocalDateTime.now());
        task.setUpdatedAt(task.getCompletedAt());
        taskMapper.updateById(task);
        operationLogService.record(context.userId(), tenantId, "CANCEL_AI_IMAGE_TASK", task.getId(), OperationResult.SUCCESS, servletRequest);
'@)
    } else {
        $source = $source.Replace('                // The variant may belong to a newer task while this execution still owns its claim.`r`n                requireActiveClaim(context);', '                throw new AiExecutionClaimLostException(context.task().id);')
    }
    $target = "$work/baseline-src/$file.java"
    New-Item -ItemType Directory -Force (Split-Path $target -Parent) | Out-Null
    [IO.File]::WriteAllText($target, $source, [Text.UTF8Encoding]::new($false))
}
$cp = "$work/live/BOOT-INF/classes;$work/live/BOOT-INF/lib/*"
$javac = 'C:/Program Files/Java/jdk-17/bin/javac.exe'
& $javac -encoding UTF-8 -cp $cp -d "$work/baseline" @($files | ForEach-Object { "$work/baseline-src/$_.java" })
if ($LASTEXITCODE) { throw 'Baseline compilation failed' }
& $javac -encoding UTF-8 -cp $cp -d "$work/candidate" @($files | ForEach-Object { "$root/backend/src/main/java/com/antshorttv/$_.java" })
if ($LASTEXITCODE) { throw 'Candidate compilation failed' }
foreach ($file in $files) {
    $name = 'com.antshorttv.' + $file.Replace('/', '.')
    $live = & $javac.Replace('javac.exe','javap.exe') -p -c -cp "$work/live/BOOT-INF/classes" $name
    $baseline = & $javac.Replace('javac.exe','javap.exe') -p -c -cp "$work/baseline" $name
    $diff = Compare-Object ($live -replace '#\d+','#N') ($baseline -replace '#\d+','#N')
    if ($diff) { Write-Output "BASELINE DIFFERENCE: $name"; $diff | Format-Table -AutoSize | Out-String -Width 300 | Write-Output }
    else { Write-Output "BASELINE MATCH: $name" }
}
$zip = [IO.Compression.ZipFile]::Open((Join-Path $work 'classes.zip'),[IO.Compression.ZipArchiveMode]::Create)
try {
    Get-ChildItem "$work/candidate" -Recurse -Filter *.class | Where-Object { -not $_.Name.Contains('$') } | ForEach-Object {
        $rel=[IO.Path]::GetRelativePath("$work/candidate",$_.FullName).Replace('\','/')
        [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip,$_.FullName,$rel) | Out-Null
    }
} finally { $zip.Dispose() }
Get-FileHash $jar -Algorithm SHA256
