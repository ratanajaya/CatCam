#Requires -Version 7.4
param(
    [Parameter(Mandatory)][ValidateSet('Pair','Retire','Status','Check','SeedClip','VerifyClip','RemoveClip','InterruptClip','DimOn','DimOff','Forget')][string]$Action,
    [ValidateSet('primary','replacement')][string]$Profile = 'primary',
    [string]$Realme
)
$ErrorActionPreference = 'Stop'
if (!$IsWindows -or $env:FIREBASE_AUTH_EMULATOR_HOST -or $env:FIREBASE_DATABASE_EMULATOR_HOST) {
    throw 'Use the Windows owner account with hosted settings'
}
$root = Split-Path $PSScriptRoot -Parent
$config = Get-Content -Raw -LiteralPath (Join-Path $root 'build/hosted-client.json') | ConvertFrom-Json
if ($config.projectId -like 'demo-*' -or $config.endpoint -cnotmatch '^https://[a-z0-9.-]+\.run\.app$' -or
    $config.apiKey -cnotmatch '^[a-zA-Z0-9_-]+$') { throw 'Check hosted settings' }
$file = Join-Path $root "build/standby-$Profile.clixml"
$auth = 'https://identitytoolkit.googleapis.com/v1/accounts:'
function Invoke-StandbyRequest([string]$Url, [hashtable]$Body, [hashtable]$Headers = @{}, [switch]$Revoked) {
    $reply = Invoke-WebRequest -Method Post -Uri $Url -Body ($Body | ConvertTo-Json -Compress) -Headers $Headers -ContentType 'application/json' -TimeoutSec 15 -SkipHttpErrorCheck -MaximumRedirection 0
    if ($Revoked) {
        if ($reply.StatusCode -ne 403) { throw 'Revoke this Controller on the Station before retiring it' }
        return
    }
    if ($reply.StatusCode -ne 200) { throw "Standby peer request failed (HTTP $($reply.StatusCode))" }
    $reply.Content | ConvertFrom-Json
}
function Save-StandbyIdentity([string]$Refresh) {
    [pscustomobject]@{
        Project = $config.projectId
        Endpoint = $config.endpoint
        Station = $station
        Controller = $controller
        Refresh = ConvertTo-SecureString $Refresh -AsPlainText -Force
    } | Export-Clixml -LiteralPath $file
}
if ($Action -eq 'Pair') {
    if (!$Realme) { throw 'Select the Realme with -Realme' }
    if (Test-Path -LiteralPath $file) {
        $prior = Import-Clixml -LiteralPath $file
        if ($prior.Station -or $prior.Project -cne $config.projectId -or $prior.Endpoint -cne $config.endpoint) {
            throw 'Profile already configured. Retire it before starting a different test.'
        }
        $controller = $prior.Controller
        $saved = [PSCredential]::new('peer', $prior.Refresh).GetNetworkCredential().Password
    } else {
        $new = Invoke-StandbyRequest ($auth + 'signUp?key=' + $config.apiKey) @{ returnSecureToken = $true }
        $controller = $new.localId
        $station = $null
        $saved = $new.refreshToken
        Save-StandbyIdentity $saved
    }
    $station = $controller | node "$root/backend/install.ts" peer $Realme
    if ($LASTEXITCODE -or $station -cnotmatch '^[a-zA-Z0-9_-]{1,128}$') {
        throw 'Check installer access. The PC profile is retained for recovery.'
    }
    Save-StandbyIdentity $saved
    Write-Output 'Paired. The Station will connect automatically.'
    return
}
$state = Import-Clixml -LiteralPath $file
if ($config.projectId -cne $state.Project -or $config.endpoint -cne $state.Endpoint) { throw 'Project mismatch' }
$controller = $state.Controller
$station = $state.Station
$refresh = [PSCredential]::new('peer', $state.Refresh).GetNetworkCredential().Password
$login = Invoke-WebRequest -Method Post -Uri ('https://securetoken.googleapis.com/v1/token?key=' + $config.apiKey) -ContentType 'application/x-www-form-urlencoded' -Body @{
    grant_type='refresh_token'; refresh_token=$refresh
} -MaximumRedirection 0 -TimeoutSec 15 -SkipHttpErrorCheck
if ($login.StatusCode -ne 200) { throw 'Device token refresh failed' }
$session = $login.Content | ConvertFrom-Json
if ($session.user_id -cne $controller) { throw 'Unexpected PC identity' }
Save-StandbyIdentity $session.refresh_token
if ($Action -eq 'Retire') {
    $null = Invoke-StandbyRequest ($config.endpoint + '/v1') @{ action='unpair'; stationId=$station } @{ Authorization="Bearer $($session.id_token)" }
}
if ($Action -in 'Forget','Retire') {
    Invoke-StandbyRequest ($config.endpoint + '/v1') @{ action='status'; stationId=$station } @{ Authorization="Bearer $($session.id_token)" } -Revoked
    $null = Invoke-StandbyRequest ($auth + 'delete?key=' + $config.apiKey) @{ idToken=$session.id_token }
    Remove-Item -LiteralPath $file
    Write-Output 'Retired the revoked PC identity'
} elseif ($Action -eq 'Status') {
    $status = Invoke-StandbyRequest ($config.endpoint + '/v1') @{ action='status'; stationId=$station } @{ Authorization="Bearer $($session.id_token)" }
    [pscustomobject]@{ Online=[bool]$status.online; Session=[bool]$status.sessionId; LastContactSeconds=if ($status.lastContactMs) { [math]::Round(($status.nowMs-$status.lastContactMs)/1000,1) } }
} else {
    @{ endpoint=$config.endpoint; stationId=$station; token=$session.id_token; action=$Action.ToLowerInvariant() } | ConvertTo-Json -Compress | node "$root/backend/test/standby-cli.ts"
    if ($LASTEXITCODE) { throw 'Fresh standby check failed' }
}
