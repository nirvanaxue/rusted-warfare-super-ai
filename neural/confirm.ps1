# One-shot field evaluation in the E: laboratory. Does not publish or replace the default.
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$runner = Join-Path $PSScriptRoot 'run.ps1'
Push-Location -LiteralPath $root
try {
  $field = 'runs/ct3/field'
  & $runner field_gate freeze
  $plan = Get-Content -Raw -LiteralPath "$field/external-plan.json" | ConvertFrom-Json
  $models = @('--model', "net0=$field/weights/projects0/actor.bin",
              '--model', "look0=$field/weights/look0/forecast.bin")
  if ($plan.chosen.Contains('risk1')) {
    $models += @('--model', "risk1=$field/weights/field_m1/risk.bin")
  }
  & $runner field external_eval --build $plan.build --maps external --arms "observe,$($plan.chosen)" --against 'v111,v110' --seeds $plan.seed --seconds $plan.deadline --clock $plan.normalization --workers 7 @models
  & $runner field_gate evaluate
  & $runner activity external_eval
} finally {
  Pop-Location
}
