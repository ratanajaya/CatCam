# PowerShell 7.4+ preserves binary output when redirecting adb exec-out.
#Requires -Version 7.4
param(
    [Parameter(Mandatory)][string]$Serial,
    [ValidateSet("probe", "switch0", "switch1", "switch2")][string]$Name = "probe",
    [switch]$Intercom
)
$ErrorActionPreference = 'Stop'
if ((adb -s $Serial shell getprop ro.product.model) -ne 'RMX3760') {
    throw 'Select the Realme C53'
}
$clip = Join-Path $PSScriptRoot "../android/station/build/probe-$(New-Guid).mp4"
try {
    adb -s $Serial exec-out run-as com.catcam.station cat "cache/$Name.mp4" > $clip
    if ($LASTEXITCODE) { throw 'Cannot read probe clip' }
    $report = ffprobe -v error -count_frames -show_entries stream=codec_name,width,height,sample_rate,avg_frame_rate,start_time,duration,bit_rate,nb_read_frames -of json $clip
    if ($LASTEXITCODE) { throw 'Cannot parse MP4' }
    $tracks = ($report | ConvertFrom-Json).streams
    $tracks | Format-Table codec_name,width,height,sample_rate,start_time,duration,nb_read_frames
    $video = $tracks | Where-Object codec_name -eq h264
    $audio = $tracks | Where-Object codec_name -eq aac
    if (!$video -or !$audio -or [int]$video.nb_read_frames -lt 2 -or [int]$audio.nb_read_frames -lt 2) {
        throw 'Expected H.264 and AAC frames'
    }
    ffmpeg -nostdin -v error -xerror -i $clip -f null -
    if ($LASTEXITCODE) { throw 'Decode failed' }
    if ($Intercom) {
        node (Join-Path $PSScriptRoot "webrtc-peer/check-intercom.mjs") $clip
        if ($LASTEXITCODE) { throw 'Intercom fixture check failed' }
    }
    $start = [double]$video.start_time - [double]$audio.start_time
    $end = $start + [double]$video.duration - [double]$audio.duration
    'Video minus audio in ms, start {0:N1}, end {1:N1}' -f ($start * 1000), ($end * 1000)
    # A short diagnostic for timeline regressions, not a perceptual sync test.
    if ([Math]::Abs($start) -gt 0.1 -or [Math]::Abs($end) -gt 0.15) {
        throw 'Check track alignment'
    }
} finally {
    if (Test-Path -LiteralPath $clip) { Remove-Item -LiteralPath $clip }
    adb -s $Serial shell run-as com.catcam.station rm -f "cache/$Name.mp4"
}
