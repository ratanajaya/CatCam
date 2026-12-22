#Requires -Version 7.4
# Build separately with -PstationVersion=N. Never enroll, install or reset from this tool.
[CmdletBinding(DefaultParameterSetName='Rehearse')]
param(
    [Parameter(Mandatory,ParameterSetName='Rehearse')][switch]$Rehearse,
    [Parameter(Mandatory,ParameterSetName='Release')][string]$KeyPath,
    [Parameter(Mandatory,ParameterSetName='Release')][string]$BackupPath,
    [Parameter(Mandatory,ParameterSetName='Project')][switch]$ProjectSigning,
    [Parameter(ParameterSetName='Project')][Parameter(ParameterSetName='Release')][switch]$CreateKey,
    [Parameter(ParameterSetName='Project')][Parameter(ParameterSetName='Release')][string]$PreviousApk,
    [ValidateSet('Station','Controller')][string]$Role = 'Station'
)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$tools = Join-Path $env:ANDROID_HOME 'build-tools/36.0.0'
$app = $Role.ToLowerInvariant()
$package = [regex]::Escape("com.catcam.$app")
$source = Join-Path $root "android/$app/build/outputs/apk/release/$app-release-unsigned.apk"
$config = Join-Path $root 'android/shared/build/generated/source/buildConfig/release/com/catcam/shared/BuildConfig.java'
$badging = & "$tools/aapt2.exe" dump badging $source
if ($LASTEXITCODE -or $badging[0] -notmatch "^package: name='$package' versionCode='(\d+)'") { throw "Expected $Role APK" }
$version = [int]$Matches[1]
$manifest = & "$tools/aapt2.exe" dump xmltree $source --file AndroidManifest.xml
if ($LASTEXITCODE -or $manifest -match 'instrumentation|PairProbe|debuggable|networkSecurityConfig' -or
    ($app -eq 'station' -and (!($manifest -match 'StationAdmin') -or !($manifest -match 'StationHome'))) -or
    ($app -eq 'controller' -and ($manifest -match 'StationAdmin|StationHome|BIND_DEVICE_ADMIN'))) { throw 'Release manifest check failed' }
# The native library resolves both packages on startup. An APK can pass signing
# and manifest checks but still abort before the first frame if R8 stripped them.
$archive = [IO.Compression.ZipFile]::OpenRead($source)
try {
    $expected = @('Lorg/jni_zero/JniZero;', 'Lorg/webrtc/ContextUtils;', 'Lorg/webrtc/PeerConnectionFactory;')
    foreach ($dex in ($archive.Entries | Where-Object { $_.Name -match '^classes\d*\.dex$' })) {
        $stream = $dex.Open()
        try {
            $bytes = [byte[]]::new($dex.Length)
            $stream.ReadExactly($bytes, 0, $bytes.Length)
            $text = [Text.Encoding]::ASCII.GetString($bytes)
            $expected = @($expected | Where-Object { !$text.Contains($_) })
        } finally { $stream.Dispose() }
    }
    if ($expected.Count) { throw 'Required WebRTC class names missing from release DEX' }
} finally { $archive.Dispose() }
$fields = Get-Content -LiteralPath $config
if (!($fields -match 'ENDPOINT = "https://[a-z0-9.-]+\.run\.app"') -or !($fields -match 'FIREBASE_KEY = "[a-zA-Z0-9_-]+"')) {
    throw 'Rebuild with the hosted configuration'
}
& "$tools/zipalign.exe" -c -P 16 4 $source
if ($LASTEXITCODE) { throw 'Check APK alignment' }

function Get-CatCamSigner([string]$Apk) {
    $report = & "$tools/apksigner.bat" verify --print-certs $Apk
    if ($LASTEXITCODE) { throw 'Bad APK signature' }
    $line = @($report | Where-Object { $_ -match '^Signer #\d+ certificate SHA-256 digest:' })
    if ($line.Count -ne 1 -or $line[0] -notmatch '([a-f0-9]{64})$') { throw 'Expected a single release signer' }
    return $Matches[1]
}

function New-CatCamSignature([string]$Key, [string]$OutputFile) {
    & "$tools/apksigner.bat" sign --ks $Key --ks-key-alias catcam --ks-pass env:CATCAM_SIGN_PASS --v4-signing-enabled false --out $OutputFile $source
    if ($LASTEXITCODE) { throw 'Signing failed' }
    Get-CatCamSigner $OutputFile
}

$work = Join-Path $root ('build/sign-' + [guid]::NewGuid())
$target = Join-Path $root "build/catcam-$app-v$version.apk"
$previous = $env:CATCAM_SIGN_PASS
if ($ProjectSigning) {
    if (!$IsWindows) { throw 'Project signing requires the Windows owner account' }
    $vault = Join-Path $root 'build/signing'
    if ($app -eq 'controller') { $vault = Join-Path $vault 'controller' }
    $KeyPath = Join-Path $vault "$app.p12"
    $BackupPath = Join-Path $vault "backup/$app.p12"
    $credential = Join-Path $vault 'password.clixml'
    $recovery = Join-Path $vault 'backup/password.clixml'
    foreach ($path in $KeyPath,$BackupPath,$credential,$recovery) {
        git -C $root check-ignore -q -- $path
        if ($LASTEXITCODE) { throw 'Signing material must be ignored and untracked' }
        if ($CreateKey -and (Test-Path -LiteralPath $path)) { throw 'Signing material already exists' }
    }
}
if ($Rehearse) {
    $KeyPath = Join-Path $work 'disposable.p12'
    $BackupPath = Join-Path $work 'copy.p12'
} else {
    if (Test-Path -LiteralPath $target) { throw 'A release exists for this version. Use a new version code.' }
    $KeyPath = [IO.Path]::GetFullPath($KeyPath, $PWD.Path)
    $BackupPath = [IO.Path]::GetFullPath($BackupPath, $PWD.Path)
    if (!$ProjectSigning -and ($KeyPath -eq $BackupPath -or $KeyPath.StartsWith("$root\", 'OrdinalIgnoreCase') -or
        $BackupPath.StartsWith("$root\", 'OrdinalIgnoreCase'))) { throw 'Use separate private paths or -ProjectSigning' }
    if ($CreateKey -and ((Test-Path -LiteralPath $KeyPath) -or (Test-Path -LiteralPath $BackupPath) -or $PreviousApk)) {
        throw 'Never replace an existing key or create a different key for an upgrade'
    }
}
$null = New-Item -ItemType Directory -Path $work
try {
    if ($Rehearse) {
        $env:CATCAM_SIGN_PASS = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
    } elseif ($ProjectSigning) {
        if ($CreateKey) {
            $null = [IO.Directory]::CreateDirectory((Split-Path $BackupPath -Parent))
            $random = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
            ConvertTo-SecureString $random -AsPlainText -Force | Export-Clixml -NoClobber -LiteralPath $credential
            $random = $null
            [IO.File]::Copy($credential, $recovery, $false)
        }
        $secret = Import-Clixml -LiteralPath $credential
        $env:CATCAM_SIGN_PASS = [PSCredential]::new('catcam', $secret).GetNetworkCredential().Password
    } else {
        $secret = Read-Host 'PKCS12 password from the owner password manager' -AsSecureString
        $env:CATCAM_SIGN_PASS = [PSCredential]::new('catcam', $secret).GetNetworkCredential().Password
    }
    if ($Rehearse -or $CreateKey) {
        & "$env:JAVA_HOME/bin/keytool.exe" -genkeypair -alias catcam -keyalg RSA -keysize 3072 -validity 12000 -storetype PKCS12 -keystore $KeyPath -storepass:env CATCAM_SIGN_PASS -dname "CN=Cat Cam $Role" -noprompt
        if ($LASTEXITCODE) { throw 'Key creation failed' }
        [IO.File]::Copy($KeyPath, $BackupPath, $false)
    }
    if ((Get-FileHash -LiteralPath $KeyPath).Hash -ne (Get-FileHash -LiteralPath $BackupPath).Hash) { throw 'Key backup mismatch' }
    $outputApk = Join-Path $work 'primary.apk'
    $signer = New-CatCamSignature $KeyPath $outputApk
    if ($ProjectSigning) {
        $backupSecret = Import-Clixml -LiteralPath $recovery
        $env:CATCAM_SIGN_PASS = [PSCredential]::new('catcam', $backupSecret).GetNetworkCredential().Password
        $backupSecret.Dispose()
    }
    $restored = New-CatCamSignature $BackupPath (Join-Path $work 'recovered.apk')
    if ($signer -ne $restored) { throw 'Restored signer mismatch' }
    if ($PreviousApk) {
        $prior = & "$tools/aapt2.exe" dump badging $PreviousApk
        if ($LASTEXITCODE -or $prior[0] -notmatch "^package: name='$package' versionCode='(\d+)'" -or
            $version -le [int]$Matches[1] -or (Get-CatCamSigner $PreviousApk) -ne $signer) {
            throw 'Upgrade must keep package, signing certificate and increase version code'
        }
    }
    if ($Rehearse) {
        "Rehearsal passed for version $version with an expendable key and restored copy"
    } else {
        if ($ProjectSigning) {
            $fingerprint = Join-Path $vault 'certificate.sha256'
            if ($CreateKey) { Set-Content -LiteralPath $fingerprint -Value $signer -NoNewline }
            if ((Get-Content -LiteralPath $fingerprint -Raw) -ne $signer) { throw 'Project signing certificate mismatch' }
        }
        [IO.File]::Copy($outputApk, $target, $false)
        "Signed $Role v$version. Check the certificate SHA-256 against your independent records."
        $signer
    }
} finally {
    $env:CATCAM_SIGN_PASS = $previous
    if ($secret) { $secret.Dispose() }
    # No recursive cleanup and no removal of owner keys or backups.
    foreach ($name in 'primary.apk','recovered.apk','disposable.p12','copy.p12') {
        $file = Join-Path $work $name
        if (Test-Path -LiteralPath $file) { Remove-Item -LiteralPath $file -Force }
    }
    Remove-Item -LiteralPath $work
}
