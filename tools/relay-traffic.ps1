param(
    [string]$WindowPath = (Join-Path (Split-Path $PSScriptRoot -Parent) 'build/relay-run-window.json')
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
$config = Get-Content (Join-Path $repo 'build/hosted-client.json') -Raw | ConvertFrom-Json
$target = Get-Content (Join-Path $repo 'build/relay-metric-instance.json') -Raw | ConvertFrom-Json
$window = Get-Content -LiteralPath $WindowPath -Raw | ConvertFrom-Json
if (!$window.start -or !$window.end) { throw 'A completed relay measurement window is required' }
$start = ([DateTimeOffset]$window.start).UtcDateTime.ToString('o')
$end = ([DateTimeOffset]$window.end).UtcDateTime.ToString('o')
$env:CLOUDSDK_CORE_DISABLE_USAGE_REPORTING = 'true'
$token = & 'C:\Users\fakew\AppData\Local\Programs\Python\Python313-arm64\python.exe' (Join-Path $repo 'build/google-cloud-sdk/lib/gcloud.py') auth print-access-token "--project=$($config.projectId)" --quiet
if ($LASTEXITCODE -ne 0) { throw 'Monitoring authentication failed' }
$headers = @{ Authorization = "Bearer $token"; 'x-goog-user-project' = $config.projectId }
$summary = @()
foreach ($direction in @('sent', 'received')) {
    $filter = 'metric.type="compute.googleapis.com/instance/network/' + $direction + '_bytes_count" AND resource.type="gce_instance" AND resource.labels.instance_id="' + $target.instanceId + '"'
    $uri = 'https://monitoring.googleapis.com/v3/projects/' + $config.projectId + '/timeSeries?filter=' + [Uri]::EscapeDataString($filter) + '&interval.startTime=' + [Uri]::EscapeDataString($start) + '&interval.endTime=' + [Uri]::EscapeDataString($end) + '&view=FULL&pageSize=1000'
    $response = Invoke-RestMethod -Uri $uri -Headers $headers -TimeoutSec 30
    if ($response.nextPageToken) { throw 'Monitoring result exceeded one page; narrow the window' }
    $points = @($response.timeSeries | ForEach-Object { $_.points } | Where-Object { $_ })
    $bytes = ($points | ForEach-Object { [long]$_.value.int64Value } | Measure-Object -Sum).Sum
    $latest = @($points | ForEach-Object { $_.interval.endTime } | Sort-Object | Select-Object -Last 1)
    $summary += [pscustomobject]@{ direction=$direction; bytes=[long]$bytes; points=$points.Count; latestPoint=if($latest.Count){$latest[0]}else{$null} }
}
$report = @{ window=$window; network=$summary; note='Platform metric points can lag and straddle the requested window; includes VM background traffic.' }
$report | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $repo 'build/relay-traffic.json')
$summary | Format-Table
