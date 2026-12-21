param(
    [string]$TerraformPath,
    [string]$BashPath,
    [switch]$WithFirebase
)

$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
if (!$TerraformPath) {
    $localTerraform = Join-Path $repo 'build/terraform.exe'
    $TerraformPath = if (Test-Path -LiteralPath $localTerraform) { $localTerraform } else { 'terraform' }
}
if (!$BashPath) {
    $gitBash = 'C:\Program Files\Git\bin\bash.exe'
    $BashPath = if (Test-Path -LiteralPath $gitBash) { $gitBash } else { 'bash' }
}
$npmPath = if ($env:OS -eq 'Windows_NT') { 'npm.cmd' } else { 'npm' }

function Invoke-Check {
    param([string]$Command, [string[]]$CommandArgs)
    & $Command @CommandArgs
    if ($LASTEXITCODE -ne 0) { throw "Local check failed: $Command $($CommandArgs -join ' ')" }
}

# Never run a real cloud plan/apply or execute the VM startup script here.
Push-Location $repo
try {
    Invoke-Check 'node' @('--test', 'tools/check-turn.test.mjs')
    Invoke-Check $BashPath @('-n', 'infra/turn.sh')
    Push-Location (Join-Path $repo 'backend')
    try {
        Invoke-Check $npmPath @('run', 'typecheck')
        Invoke-Check $npmPath @('run', 'build')
        Invoke-Check $npmPath @('test')
        if ($WithFirebase) { Invoke-Check $npmPath @('run', 'test:firebase') }
    } finally { Pop-Location }
    Push-Location (Join-Path $repo 'infra')
    try {
        Invoke-Check $TerraformPath @('init', '-backend=false', '-input=false', '-lockfile=readonly', '-no-color')
        Invoke-Check $TerraformPath @('fmt', '-check', '-recursive')
        Invoke-Check $TerraformPath @('validate', '-no-color')
        Invoke-Check $TerraformPath @('test', '-no-color')
    } finally { Pop-Location }
} finally { Pop-Location }
Write-Output 'Local deployment checks passed. Hosted acceptance remains unverified.'
