param(
    [ValidateSet('Register', 'Status', 'Session')][string]$Action = 'Status',
    [string]$Email,
    [switch]$SendVerification,
    [string]$ConfigPath = (Join-Path (Split-Path $PSScriptRoot -Parent) 'build/hosted-client.json'),
    [string]$StatePath = (Join-Path (Split-Path $PSScriptRoot -Parent) 'build/enrollment.clixml')
)
$ErrorActionPreference = 'Stop'
if (!$IsWindows) { throw 'Enrollment storage requires Windows user-bound DPAPI' }
$config = Get-Content -LiteralPath $ConfigPath -Raw | ConvertFrom-Json
if (!$config.projectId -or $config.projectId.StartsWith('demo-') -or !$config.apiKey) { throw 'Hosted configuration required' }
if ($env:FIREBASE_AUTH_EMULATOR_HOST -or $env:FIREBASE_DATABASE_EMULATOR_HOST) { throw 'Remove emulator settings' }

function Invoke-Account {
    param([string]$Method, [hashtable]$Body)
    $response = Invoke-WebRequest -Method Post -Uri ("https://identitytoolkit.googleapis.com/v1/accounts:" + $Method + '?key=' + $config.apiKey) -ContentType 'application/json' -Body ($Body | ConvertTo-Json -Compress) -SkipHttpErrorCheck -TimeoutSec 20
    if ($response.StatusCode -ne 200) { throw "Firebase enrollment action failed (HTTP $($response.StatusCode)); no credentials logged" }
    return $response.Content | ConvertFrom-Json
}
function Unprotect-Value([Security.SecureString]$Value) {
    return [PSCredential]::new('catcam', $Value).GetNetworkCredential().Password
}

if (Test-Path -LiteralPath $StatePath) {
    $state = Import-Clixml -LiteralPath $StatePath
    if ($state.ProjectId -ne $config.projectId) { throw 'Saved enrollment belongs to another project' }
    if ($Email -and $Email -ne $state.Email) { throw 'Saved enrollment belongs to another email; do not overwrite it' }
} elseif ($Action -eq 'Register') {
    if (!$Email -or !$SendVerification) { throw 'Register requires an email and explicit -SendVerification authorization' }
    $password = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
    $created = Invoke-Account 'signUp' @{ email=$Email; password=$password; returnSecureToken=$true }
    $state = [pscustomobject]@{
        ProjectId=$config.projectId; Email=$Email; Uid=$created.localId
        Password=ConvertTo-SecureString $password -AsPlainText -Force
        VerificationSent=$false
    }
    # Export-Clixml encrypts SecureString values with the current Windows user's DPAPI.
    $state | Export-Clixml -LiteralPath $StatePath
    $password = $null
} else { throw 'No enrollment state; register an account first' }

$login = Invoke-Account 'signInWithPassword' @{ email=$state.Email; password=(Unprotect-Value $state.Password); returnSecureToken=$true }
if ($login.localId -ne $state.Uid) { throw 'Enrollment identity changed' }
$user = (Invoke-Account 'lookup' @{ idToken=$login.idToken }).users[0]
if ($Action -eq 'Register' -and !$user.emailVerified -and !$state.VerificationSent) {
    if (!$SendVerification) { throw 'Verification email requires explicit -SendVerification' }
    $null = Invoke-Account 'sendOobCode' @{ requestType='VERIFY_EMAIL'; idToken=$login.idToken }
    $state.VerificationSent = $true
    $state | Export-Clixml -LiteralPath $StatePath
    Write-Output 'One Firebase verification email sent. Open its link to finish enrollment.'
}
if ($Action -eq 'Session') {
    if (!$user.emailVerified) { throw 'Complete email verification before pairing' }
    # Machine-only output: the headless fixture captures this in memory, never logs it.
    @{ email=$state.Email; password=(Unprotect-Value $state.Password); token=$login.idToken } | ConvertTo-Json -Compress
} else {
    [pscustomobject]@{ ProjectId=$config.projectId; EmailVerified=[bool]$user.emailVerified; VerificationSent=$state.VerificationSent }
}
