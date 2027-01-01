# Tests a fresh owner's deployment with a simulated phone. Use before binding a real phone.
param([switch]$Screenshots)
$ErrorActionPreference='Stop'
Push-Location (Split-Path $PSScriptRoot -Parent)
$oldUrl=$env:TEST_PUBLIC_BROWSER
$oldShots=$env:TEST_SHOTS
try{
    if(Test-Path .private/bound-device.txt){throw 'Real device bound. Do not run this probe.'}
    if(!$env:TEST_CHROME){throw 'Set TEST_CHROME to a local Chrome installation'}
    $env:TEST_PUBLIC_BROWSER=(Get-Content .private/url.txt -Raw).Trim()
    if($Screenshots){$env:TEST_SHOTS='1'}
    $cred=Import-Clixml .private/device.xml
    if($env:TEST_PUBLIC_BROWSER -cnotmatch '^https://[a-z0-9-]+\.[a-z0-9-]+\.workers\.dev$' -or !$env:TEST_PUBLIC_BROWSER.StartsWith("https://$($cred.UserName).")){throw 'Verify deployment URL'}
    Set-Location relay
    $cred.GetNetworkCredential().Password | node --test-isolation=none --test --test-name-pattern='fresh browser session' test.mjs | Tee-Object -FilePath ../dist/published-browser.txt
    if($LASTEXITCODE){throw 'Published browser/MCP test failed'}
}finally{
    $env:TEST_PUBLIC_BROWSER=$oldUrl
    $env:TEST_SHOTS=$oldShots
    Pop-Location
}
