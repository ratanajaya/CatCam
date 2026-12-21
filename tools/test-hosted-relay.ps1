param([switch]$Run)
$ErrorActionPreference = 'Stop'
if (!$Run) { throw 'Explicit -Run is required: this temporarily updates the hosted API' }
$repo = Split-Path $PSScriptRoot -Parent
$terraform = Join-Path $repo 'build/terraform.exe'
function Check-Exit([string]$Step) { if ($LASTEXITCODE -ne 0) { throw "$Step failed" } }
function Set-RelayMode([bool]$Force, [int]$Lifetime) {
    Push-Location (Join-Path $repo 'infra')
    try {
        & $terraform plan '-input=false' '-no-color' "-var=force_relay=$($Force.ToString().ToLowerInvariant())" "-var=turn_ttl_seconds=$Lifetime" '-out=relay-mode.tfplan' | Select-Object -Last 8
        Check-Exit 'Relay plan'
        $plan = & $terraform show '-json' 'relay-mode.tfplan' | ConvertFrom-Json
        Check-Exit 'Relay plan inspection'
        $instance = @($plan.resource_changes | Where-Object address -eq 'google_compute_instance.turn')[0].change.after
        if (!$instance.instance_id) { throw 'Existing relay monitoring identity required' }
        @{ instanceId=$instance.instance_id; zone=$instance.zone } | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $repo 'build/relay-metric-instance.json')
        foreach ($change in $plan.resource_changes) {
            if (($change.change.actions -join ',') -ne 'no-op' -and
                ($change.address -ne 'google_cloud_run_v2_service.api' -or ($change.change.actions -join ',') -ne 'update')) {
                throw 'Refusing relay test plan that changes anything except the existing API revision'
            }
        }
        & $terraform apply '-input=false' '-no-color' 'relay-mode.tfplan'
        Check-Exit 'Relay apply'
    } finally { Pop-Location }
}
Push-Location $repo
try {
    $matches = @((& adb devices -l) | Select-String '^([\S]+)\s+device\s+.*model:RMX3760\b')
    if ($matches.Count -ne 1) { throw 'Connect exactly one authorized Realme C53' }
    $phone = $matches[0].Matches[0].Groups[1].Value
    function Phone { & adb -s $phone @args; Check-Exit 'ADB operation' }
    $pkg = 'com.catcam.station'
    $dump = Phone shell dumpsys package $pkg | Out-String
    $prior = @{}
    foreach ($permission in @('android.permission.CAMERA', 'android.permission.RECORD_AUDIO')) {
        $prior[$permission] = [regex]::IsMatch($dump, [regex]::Escape($permission) + ': granted=true')
    }
    $window = @{}
    try {
        foreach ($role in @('controller', 'station')) {
            Phone shell am force-stop "com.catcam.$role"
            Phone install -r "android/$role/build/outputs/apk/debug/$role-debug.apk"
        }
        Set-RelayMode $true 150
        $window.start = [DateTimeOffset]::UtcNow.ToString('o')
        foreach ($permission in $prior.Keys) { Phone shell pm grant $pkg $permission }
        Push-Location (Join-Path $repo 'backend')
        try {
            node test/phone.ts --media --hosted ../build/hosted-client.json --relay
            Check-Exit 'Hosted relay media checks'
        } finally { Pop-Location }
    } finally {
        $window.end = [DateTimeOffset]::UtcNow.ToString('o')
        $window | ConvertTo-Json | Set-Content -LiteralPath build/relay-run-window.json
        # Restore the hosted policy even if phone cleanup encounters a failure.
        try {
            foreach ($role in @('controller', 'station')) { Phone shell am force-stop "com.catcam.$role" }
            foreach ($permission in $prior.Keys) { if (!$prior[$permission]) { Phone shell pm revoke $pkg $permission } }
        } finally { Set-RelayMode $false 3600 }
    }
} finally { Pop-Location }
