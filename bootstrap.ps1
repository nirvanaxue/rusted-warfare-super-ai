[CmdletBinding()]
param([switch]$SkipBuild, [string]$RwxArchive)

$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$local = Join-Path $root '.local'
$downloads = Join-Path $local 'downloads'
$toolchains = Join-Path $local 'toolchains'
$upstream = Join-Path $local 'upstream'
$lock = Get-Content -Raw -LiteralPath (Join-Path $root 'environment.json') | ConvertFrom-Json
New-Item -ItemType Directory -Force -Path $downloads, $toolchains, $upstream | Out-Null

function Invoke-Checked {
    param([string]$File, [string[]]$Arguments)
    & $File @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$File failed with exit code $LASTEXITCODE" }
}

function Get-Archive {
    param([string]$FileName, [string]$Url, [string]$Hash)
    $file = Join-Path $downloads $FileName
    if ((Test-Path -LiteralPath $file) -and ((Get-FileHash -LiteralPath $file).Hash -eq $Hash)) {
        return $file
    }
    $partial = $file + '.partial'
    Invoke-Checked 'curl.exe' @('-fLsS','--retry','2','--connect-timeout','20','--max-time','900','-o',$partial,$Url)
    if ((Get-FileHash -LiteralPath $partial).Hash -ne $Hash) { throw "Checksum mismatch for $FileName" }
    Move-Item -Force -LiteralPath $partial -Destination $file
    return $file
}

$jdk = Join-Path $toolchains $lock.jdk.folder
if (-not (Test-Path -LiteralPath (Join-Path $jdk 'bin/java.exe'))) {
    $archive = Get-Archive 'oracle25.zip' $lock.jdk.url $lock.jdk.sha256
    Invoke-Checked 'tar.exe' @('-xf',$archive,'-C',$toolchains)
}
$gradle = Join-Path $toolchains $lock.gradle.folder
if (-not (Test-Path -LiteralPath (Join-Path $gradle 'bin/gradle.bat'))) {
    $archive = Get-Archive 'gradle.zip' $lock.gradle.url $lock.gradle.sha256
    Invoke-Checked 'tar.exe' @('-xf',$archive,'-C',$toolchains)
}
$source = Join-Path $upstream $lock.rwx.folder
$marker = Join-Path $source '.rwai-verified'
if (-not (Test-Path -LiteralPath $marker)) {
    if (-not (Test-Path -LiteralPath (Join-Path $source 'gradlew.bat')) -or $RwxArchive) {
        if (-not $RwxArchive) {
            $RwxArchive = Join-Path $downloads 'rwx-verified-source.zip'
            if (-not (Test-Path -LiteralPath $RwxArchive)) {
                $route = "repos/$($lock.rwx.repo)/zipball/$($lock.rwx.revision)"
                & gh api $route > ($RwxArchive + '.partial')
                if ($LASTEXITCODE -ne 0) { throw 'GitHub source download failed. Supply -RwxArchive with a local archive.' }
                Move-Item -Force -LiteralPath ($RwxArchive + '.partial') -Destination $RwxArchive
            }
        }
        # The large upstream web videos are unnecessary for the engine build.
        & tar.exe -xf $RwxArchive -C $upstream --exclude '*/web/*'
        $codeloadSource = Join-Path $upstream ("RWX-Agent-" + $lock.rwx.revision)
        if ((Test-Path -LiteralPath $codeloadSource) -and (-not (Test-Path -LiteralPath $source))) {
            Move-Item -LiteralPath $codeloadSource -Destination $source
        }
        # Verify the source set below, including when the archive ends inside
        # an excluded directory.
    }
    Invoke-Checked 'uv' @('run','--python','3.12','--offline','python',(Join-Path $root 'verify_upstream.py'),$source)
    Set-Content -LiteralPath $marker -Value $lock.rwx.revision
}
if ($SkipBuild) { return }

$overlay = Join-Path $root 'overlay'
if (Test-Path -LiteralPath $overlay) {
    foreach ($file in Get-ChildItem -LiteralPath $overlay -Recurse -File) {
        $destination = Join-Path $source ([IO.Path]::GetRelativePath($overlay, $file.FullName))
        New-Item -ItemType Directory -Force -Path (Split-Path -Parent $destination) | Out-Null
        Copy-Item -Force -LiteralPath $file.FullName -Destination $destination
    }
}
$catalog = Join-Path $source 'core/src/main/java/com/corrodinggames/rts/game/ai/custom/CustomAiCatalog.java'
$catalogContent = Get-Content -Raw -LiteralPath $catalog
$entry = '                com.corrodinggames.rts.game.ai.custom.training.TrainingStrategy.definition(),'
if (-not $catalogContent.Contains($entry)) {
    $anchor = '                CustomHighAiStrategy.definition(),'
    if (-not $catalogContent.Contains($anchor)) { throw 'Custom AI catalog differs from the pinned source' }
    [IO.File]::WriteAllText($catalog, $catalogContent.Replace($anchor, $entry + "`n" + $anchor))
}
$catalogContent = Get-Content -Raw -LiteralPath $catalog
$nextClass = 'com.corrodinggames.rts.game.ai.custom.training.TrainingStrategy'
$next = "                $nextClass.duelDefinition(false),`n                $nextClass.duelDefinition(true),"
if (-not $catalogContent.Contains("$nextClass.duelDefinition(false)")) {
    [IO.File]::WriteAllText($catalog, $catalogContent.Replace($entry, $entry + "`n" + $next))
}
# Map loading computes clearance before a replay has restored its initial buildings.
# GameSaver refreshes building costs but omits the water clearance field.
$reader = Join-Path $source 'core/src/main/java/com/corrodinggames/rts/gameFramework/ReplayEngine.java'
$java = Get-Content -LiteralPath $reader -Raw
$water = 'gameEngine.pathfindingEngine.a(com.corrodinggames.rts.game.units.UnitMovementType.WATER).a((OrderableUnit) null);'
if (-not $java.Contains($water)) {
    $loadSave = 'gameEngine.gameSaver.readSaveFromStream(this.gameInputStream, false, false, false);'
    if (-not $java.Contains($loadSave)) { throw 'Unexpected replay reader version' }
    $rebuild = "`n            if (gameEngine.currentTick == 0) {`n                $water`n            }"
    [IO.File]::WriteAllText($reader, $java.Replace($loadSave, $loadSave + $rebuild))
}
Invoke-Checked 'uv' @('run','--python','3.12','--offline','python',(Join-Path $root 'prepare_map.py'),$source)
$env:JAVA_HOME = $jdk
$env:GRADLE_USER_HOME = Join-Path $local 'gradle-home'
Push-Location -LiteralPath $source
try {
    Invoke-Checked (Join-Path $gradle 'bin/gradle.bat') @('--console=plain', '--max-workers=4', ':desktop:headlessDist')
} finally {
    Pop-Location
}
