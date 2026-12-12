$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$work = Join-Path $root '.temp/owner-dedup'
New-Item -ItemType Directory -Force "$work/baseline-src", "$work/baseline", "$work/live", "$work/candidate" | Out-Null
$files = @(
    'script/AssetNormalizationService',
    'script/CharacterVariantReferenceFallback',
    'workflowagent/tool/ScreenplayToolDataService',
    'workflowagent/tool/ScreenplayToolConfiguration'
)
foreach ($file in $files) {
    $source = Get-Content "$root/backend/src/main/java/com/antshorttv/$file.java" -Raw
    if ($file.EndsWith('AssetNormalizationService')) {
        $source = [regex]::Replace($source, '(?m)^.*\+ "同一主人.*\r?\n.*\r?\n.*\r?\n', '')
        $source = [regex]::Replace($source, '(?m)^.*DefaultVariantDeduplicator\.deduplicate.*\r?\n', '')
    } elseif ($file.EndsWith('ScreenplayToolDataService')) {
        $source = [regex]::Replace($source, '(?m)^.*result.put\("propIdentityRules".*\r?\n.*\r?\n.*\r?\n', '')
    } elseif ($file.EndsWith('ScreenplayToolConfiguration')) {
        $source = [regex]::Replace($source, '(?m)^.*fields.putObject\("propIdentityRules".*\r?\n', '')
    } else {
        $source = git -C $root show "HEAD:backend/src/main/java/com/antshorttv/$file.java" | Out-String
    }
    $target = "$work/baseline-src/$file.java"
    New-Item -ItemType Directory -Force (Split-Path $target -Parent) | Out-Null
    [IO.File]::WriteAllText($target, $source, [Text.UTF8Encoding]::new($false))
}
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::OpenRead("$root/.temp/owner-dedup-live.jar")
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
$cp = "$work/live/BOOT-INF/classes;$work/live/BOOT-INF/lib/*"
$javac = 'C:/Program Files/Java/jdk-17/bin/javac.exe'
& $javac -encoding UTF-8 -cp $cp -d "$work/baseline" @($files | ForEach-Object { "$work/baseline-src/$_.java" })
if ($LASTEXITCODE) { throw 'Baseline compilation failed' }
& $javac -encoding UTF-8 -cp $cp -d "$work/candidate" @($files | ForEach-Object { "$root/backend/src/main/java/com/antshorttv/$_.java" }) "$root/backend/src/main/java/com/antshorttv/script/DefaultVariantDeduplicator.java"
if ($LASTEXITCODE) { throw 'Candidate compilation failed' }
foreach ($file in $files) {
    $name = 'com.antshorttv.' + $file.Replace('/', '.')
    $live = & 'C:/Program Files/Java/jdk-17/bin/javap.exe' -p -c -cp "$work/live/BOOT-INF/classes" $name
    $baseline = & 'C:/Program Files/Java/jdk-17/bin/javap.exe' -p -c -cp "$work/baseline" $name
    $live = $live -replace '#\d+', '#N'
    $baseline = $baseline -replace '#\d+', '#N'
    $diff = Compare-Object $live $baseline
    if ($diff) {
        Write-Output "DIFFERENCE: $name"
        $diff | Format-Table -AutoSize | Out-String -Width 300 | Write-Output
    } else { Write-Output "BASELINE MATCH: $name" }
}
