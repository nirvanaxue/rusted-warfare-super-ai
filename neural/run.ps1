# Run from the independent E: checkout. Child processes inherit only these local overrides.
$ErrorActionPreference = 'Stop'
if ($args.Count -lt 1) { throw 'Expected module, e.g. league, train, twins or export' }
$module = $args[0]
$rest = @($args | Select-Object -Skip 1)
$root = Split-Path -Parent $PSScriptRoot
$local = Join-Path $root '.local'
$prior = @{}
$vars = @{
  JAVA_HOME = "$local\toolchains\jdk-25.0.5"
  GRADLE_USER_HOME = "$local\gradle-home"
  UV_CACHE_DIR = "$local\uv-cache"
  TORCH_HOME = "$local\torch"
  CUDA_CACHE_PATH = "$local\cuda-cache"
  TMP = "$local\temp"
  TEMP = "$local\temp"
  PYTHONDONTWRITEBYTECODE = '1'
  PYTHONNOUSERSITE = '1'
  OMP_NUM_THREADS = '2'
  MKL_NUM_THREADS = '2'
  PYTHONPATH = ''
}
$learning = $module -in @('train','export','recurrent','budget_export','history_check','forecast','intent','field_export','portfolio','outlook','outlook_check','harbor','harbor_check','navigator','navigator_check','sea_calibration','town.apprentice','town.draft','town.parity','advance.train','advance.parity','branch.fit','branch.parity')
if ($learning) {
  $python = "$local\torch310\python.exe"
  $vars['Path'] = "$local\torch310;$local\torch310\Library\bin;$env:Path"
  $vars['PYTHONPATH'] = "$local\onnx310"
}
Push-Location -LiteralPath $root
try {
  foreach ($key in $vars.Keys) {
    $prior[$key] = [Environment]::GetEnvironmentVariable($key,'Process')
    [Environment]::SetEnvironmentVariable($key,$vars[$key],'Process')
  }
  if (-not $learning) {
    $python = uv python find --offline 3.12
    if ($LASTEXITCODE -ne 0) { throw 'Python 3.12 missing' }
  }
  & $python -B -X utf8 -u -m "neural.$module" @rest
  if ($LASTEXITCODE -ne 0) { throw "neural.$module failed" }
} finally {
  Pop-Location
  foreach ($key in $prior.Keys) {
    [Environment]::SetEnvironmentVariable($key,$prior[$key],'Process')
  }
}
