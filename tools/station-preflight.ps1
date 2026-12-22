#Requires -Version 7.4
# Read-only inventory. Never print installed accounts, user names or the ADB serial.
$ErrorActionPreference = 'Stop'
$phones = @(adb devices -l | ForEach-Object {
    if ($_ -match '^(\S+)\s+device\s+.*model:RMX3760\b') { $Matches[1] }
})
if ($phones.Count -ne 1) { throw 'Expected one connected Realme C53' }
$phone = $phones[0]
function Read-CatCamDevice {
    $value = adb -s $phone shell @args
    if ($LASTEXITCODE) { throw 'Read-only Realme check failed' }
    return $value
}
if ((Read-CatCamDevice getprop ro.product.model) -ne 'RMX3760') { throw 'Wrong handset' }
# Realme omits an uninitialized secondary user from "pm list users". DPM still counts it.
$users = @(Read-CatCamDevice dumpsys user | ForEach-Object {
    if ($_ -match '^\s*UserInfo\{(\d+):') { [int]$Matches[1] }
})
$owners = Read-CatCamDevice dpm list-owners
$accountCounts = @(Read-CatCamDevice dumpsys account | ForEach-Object {
    if ($_ -match '^\s*Accounts: (\d+)\s*$') { [int]$Matches[1] }
})
$keyguard = Read-CatCamDevice dumpsys window policy
$packages = Read-CatCamDevice pm list packages com.catcam
$station = Read-CatCamDevice dumpsys package com.catcam.station
$homeActivity = Read-CatCamDevice cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
$tasks = Read-CatCamDevice dumpsys activity activities
[pscustomobject]@{
    Model = 'RMX3760'
    Android = Read-CatCamDevice getprop ro.build.version.release
    OneUser = $users.Count -eq 1 -and $users[0] -eq 0
    NoOwnersReported = [bool]($owners -match '(No owners|0 owners)')
    NoAccountsConfirmed = $users.Count -gt 0 -and $accountCounts.Count -eq $users.Count -and !($accountCounts -gt 0)
    SecureKeyguard = if ($keyguard -match '^\s*secure=true') { 'Yes' }
        elseif ($keyguard -match '^\s*secure=false') { 'No' } else { 'Unknown' }
    ControllerAbsent = !($packages -match '^package:com.catcam.controller$')
    StationPresent = [bool]($packages -match '^package:com.catcam.station$')
    DebugStation = [bool]($station -match '\bDEBUGGABLE\b')
    StationDeviceOwner = [bool]($owners -match 'com\.catcam\.station/\.StationAdmin,DeviceOwner')
    StationHome = [bool]($homeActivity -match '^com\.catcam\.station/\.StationHome$')
    LockTaskActive = [bool]($tasks -match 'mLockTaskModeState=LOCKED')
    BackupAndRecovery = 'Require separate verification before provisioning'
}
