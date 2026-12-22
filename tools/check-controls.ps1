#Requires -Version 7.4
param(
    [ValidateSet('both','station','controller')][string]$Role = 'both',
    [ValidateSet('all','monitor','features')][string]$Scenario = 'all',
    [switch]$Install,
    [switch]$CheckDenied
)
$ErrorActionPreference = 'Stop'
$phones = @(adb devices -l | ForEach-Object {
    if ($_ -match '^(\S+)\s+device\s+.*model:RMX3760\b') { $Matches[1] }
})
if ($phones.Count -ne 1) { throw 'Expected one connected Realme C53' }
$phone = $phones[0]
function Invoke-CatCamAdb {
    & adb -s $phone @args
    if ($LASTEXITCODE) { throw 'Realme command failed' }
}
if ((Invoke-CatCamAdb shell getprop ro.product.model) -ne 'RMX3760') { throw 'Wrong handset' }
$roles = @('station','controller') | Where-Object { $Role -eq 'both' -or $Role -eq $_ }
$added = @()
$oldRole = $env:CATCAM_ROLE
$oldScenario = $env:CATCAM_SCENARIO
Push-Location (Join-Path $PSScriptRoot '../backend')
try {
    $env:CATCAM_ROLE = $Role
    $env:CATCAM_SCENARIO = $Scenario
    Invoke-CatCamAdb shell am force-stop com.catcam.station
    Invoke-CatCamAdb shell am force-stop com.catcam.controller
    foreach ($name in $roles) {
        $pkg = "com.catcam.$name"
        if ($Install) {
            $apk = "../android/$name/build/outputs/apk/debug/$name-debug.apk"
            Invoke-CatCamAdb install -r $apk
        }
        $state = Invoke-CatCamAdb shell dumpsys package $pkg
        $permissions = 'android.permission.CAMERA','android.permission.RECORD_AUDIO'
        $needed = @($permissions | Where-Object { !($state -match "${_}: granted=true") })
        if ($CheckDenied -and $needed.Count -eq 2) {
            $runner = if ($name -eq 'station') { '.StationPairProbe' } else { 'com.catcam.shared.PairProbe' }
            $result = Invoke-CatCamAdb shell am instrument -w -e deniedOnly true "$pkg/$runner"
            if (!($result -match 'PairProbe passed denied=true')) { throw "$name permission check failed" }
            "$name permission denial passed"
            Invoke-CatCamAdb shell am force-stop $pkg
        }
        foreach ($permission in $needed) {
            Invoke-CatCamAdb shell pm grant $pkg $permission
            $added += @{ package = $pkg; permission = $permission }
        }
    }
    npm run test:controls
    if ($LASTEXITCODE) { throw 'Controls check failed' }
} finally {
    $env:CATCAM_ROLE = $oldRole
    $env:CATCAM_SCENARIO = $oldScenario
    Pop-Location
    foreach ($name in $roles) { adb -s $phone shell am force-stop "com.catcam.$name" }
    foreach ($change in $added) {
        adb -s $phone shell pm revoke $change.package $change.permission
        if ($LASTEXITCODE) { Write-Warning "Check permission restoration for $($change.package)" }
    }
}
