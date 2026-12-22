#Requires -Version 7.4
# Run locally as the original Windows owner, in a private PowerShell window.
param(
    [Parameter(Mandatory)][ValidateSet('Pin', 'Recovery', 'Signing', 'ControllerSigning', 'OwnerEmail', 'OwnerPassword')][string]$Item
)
$ErrorActionPreference = 'Stop'
if (!$IsWindows) { throw 'Use the original Windows account.' }
$folder = Join-Path (Split-Path $PSScriptRoot -Parent) 'build/signing'
if ($Item -in 'OwnerEmail','OwnerPassword') {
    $owner = Import-Clixml -LiteralPath (Join-Path (Split-Path $PSScriptRoot -Parent) 'build/enrollment.clixml')
    if ($Item -eq 'OwnerEmail') { Write-Host $owner.Email; return }
    $secret = $owner.Password
} elseif ($Item -in 'Signing','ControllerSigning') {
    if ($Item -eq 'ControllerSigning') { $folder = Join-Path $folder 'controller' }
    $secret = Import-Clixml -LiteralPath (Join-Path $folder 'password.clixml')
} else {
    $codes = Import-Clixml -LiteralPath (Join-Path $folder 'administrator.clixml')
    $secret = $codes.$Item
}
if ($secret -isnot [Security.SecureString]) { throw 'Cannot open the saved secret.' }
try {
    Write-Host ([PSCredential]::new('station', $secret).GetNetworkCredential().Password)
} finally { $secret.Dispose() }
