# Simulated traffic only. Never displace an active phone.
param([Parameter(Mandatory,ParameterSetName='lab')][ValidatePattern('^lab-[0-9a-f]{12}\.txt$')][string]$Lab,[Parameter(Mandatory,ParameterSetName='published')][switch]$Published)
$ErrorActionPreference='Stop'
Set-Location (Split-Path $PSScriptRoot -Parent)
if($Published){
    if(Test-Path .private/bound-device.txt){throw 'A real phone registration is configured. Do not run this probe.'}
    $local=(Get-Content .private/url.txt -Raw).Trim()
    $cred=Import-Clixml .private/device.xml
    if($local -cnotmatch '^https://[a-z0-9-]+\.[a-z0-9-]+\.workers\.dev$' -or !$local.StartsWith("https://$($cred.UserName).")){throw 'Check deployment URL'}
    $lines=@('', $local, $cred.GetNetworkCredential().Password)
}else{
$lines=Get-Content -LiteralPath (Join-Path '.private' $Lab) -Encoding utf8
if($lines.Count -ne 4 -or $lines[1] -cnotmatch '^https://[a-z0-9-]+\.trycloudflare\.com$' -or
   $lines[2] -cnotmatch '^[0-9a-f]{64}$' -or $lines[3] -cnotmatch '^.+ (http://127\.0\.0\.1:[0-9]+)$'){throw 'Invalid temporary lab'}
$local=$Matches[1]
}
$check=Invoke-RestMethod "$local/health" -TimeoutSec 5
if(!$check.ready -or $check.service -ne 'dafeilong'){throw 'No active lab'}
$state=Invoke-WebRequest "$local/api/call" -Method Post -ContentType 'application/json' -Body '{"op":"status"}' -SkipHttpErrorCheck -TimeoutSec 10
if($state.StatusCode -ne 503 -or ($state.Content | ConvertFrom-Json).error -ne 'OFFLINE'){throw 'Room in use or unavailable'}
try{
    $env:TEST_RELAY_URL=$local
    $env:TEST_DEVICE_URL=$lines[1]
    $env:TEST_RELAY_KEY=$lines[2]
    & .\android\gradlew.bat -p android :app:testDebugUnitTest --tests 'cn.dafeilong.bridge.WireTest' --offline --rerun --console plain
    if($LASTEXITCODE){throw 'Android public transport test failed'}
    $xml=Get-Content 'android/app/build/test-results/testDebugUnitTest/TEST-cn.dafeilong.bridge.WireTest.xml' -Raw
    $times=[regex]::Matches($xml,'OKHTTP_PUBLIC_\w+_MS=\d+')
    if($times.Count -ne 3){throw 'Transport evidence incomplete'}
    $log=if($Published){'dist/workers-wire.txt'}else{'dist/public-wire.txt'}
    $times.Value | Tee-Object -FilePath $log
}finally{
    Remove-Item Env:\TEST_RELAY_KEY, Env:\TEST_DEVICE_URL, Env:\TEST_RELAY_URL -ErrorAction SilentlyContinue
}
