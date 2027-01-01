param([switch]$Publish,[switch]$Login,[switch]$ShowSetup,
    [ValidatePattern('^DF1-[a-f0-9]{64}$')][string]$DeviceFingerprint,[switch]$UseSetupKey)
$ErrorActionPreference='Stop'
Set-Location (Split-Path $PSScriptRoot -Parent)
$vault=Join-Path $PWD '.private'
New-Item -ItemType Directory -Force .private,dist | Out-Null
$controller=Join-Path $vault 'device.xml'
if(!(Test-Path $controller)){
    $rng=[Security.Cryptography.RandomNumberGenerator]::Create()
    $buf=New-Object byte[] 32
    $rng.GetBytes($buf)
    $secret=([BitConverter]::ToString($buf)).Replace('-','').ToLower()
    $instance='dafeilong-'+[Guid]::NewGuid().ToString('N').Substring(0,10)
    [PSCredential]::new($instance,(ConvertTo-SecureString $secret -AsPlainText -Force)) | Export-Clixml $controller
}
$cred=Import-Clixml $controller
$instance=$cred.UserName
$key=$cred.GetNetworkCredential().Password
$bound=Join-Path $vault 'bound-device.txt'
if($DeviceFingerprint -and $UseSetupKey){throw 'Choose one device registration method'}
if(($DeviceFingerprint -or $UseSetupKey) -and (!$Publish -or $ShowSetup)){throw 'Changing devices requires -Publish'}
if((Test-Path $bound) -and !$UseSetupKey){$key=(Get-Content $bound -Raw).Trim()}
if($DeviceFingerprint){$key=$DeviceFingerprint}
if($key -cnotmatch '^(DF1-)?[a-f0-9]{64}$'){throw 'Invalid device registration'}
if($ShowSetup){
    if(!(Test-Path .private/url.txt)){throw 'Publish first'}
    Get-Content .private/url.txt
    if($key.StartsWith('DF1-')){Write-Host 'Bound to a phone-generated key. Keep it on that phone.';return}
    Write-Host $key
    return
}
& "$PSScriptRoot/StageApk.ps1"
$env:WRANGLER_SEND_METRICS='false'
$env:WRANGLER_HIDE_BANNER='true'
Push-Location relay
$file=Join-Path $vault ([Guid]::NewGuid().ToString('N')+'.json')
try{
    if(!(Test-Path node_modules/wrangler/bin/wrangler.js)){
        & npm.cmd ci --no-fund --no-audit
        if($LASTEXITCODE){throw 'npm ci failed'}
    }
    $wrangler='node_modules/wrangler/bin/wrangler.js'
    if($Login){
        & node $wrangler login --scopes account:read user:read workers_scripts:write
        if($LASTEXITCODE){throw 'Sign in to your Cloudflare account and allow Wrangler'}
    }
    $first=!(Test-Path (Join-Path $vault 'url.txt'))
    $opts=@('deploy','--name',$instance)
    if(!$Publish){ $opts+=@('--dry-run','--outdir','../dist/worker') }
    else{
        $registration=$key
        if(!$key.StartsWith('DF1-')){
            $sha=[Security.Cryptography.SHA256]::Create()
            try{$registration='DF1-'+([BitConverter]::ToString($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes($key)))).Replace('-','').ToLowerInvariant()}
            finally{$sha.Dispose()}
        }
        $secrets=@{DEVICE_KEY=$registration}
        $additional=Join-Path $vault 'devices.json'
        if(Test-Path -LiteralPath $additional){
            $devices=Get-Content -LiteralPath $additional -Raw|ConvertFrom-Json -AsHashtable
            foreach($alias in $devices.Keys){
                if($alias -eq 'personal' -or $alias -cnotmatch '^[a-zA-Z0-9_-]+$' -or $devices[$alias] -cnotmatch '^DF1-[a-f0-9]{64}$'){throw 'Invalid extra enrollment'}
            }
            $secrets.DEVICE_KEYS=ConvertTo-Json -InputObject $devices -Compress
        }
        $secrets|ConvertTo-Json -Compress|Set-Content $file -Encoding ascii
        $opts+=@('--secrets-file',$file)
    }
    $lines=& node $wrangler @opts | Tee-Object -Variable captured
    $lines|ForEach-Object { Write-Host $_ }
    if($LASTEXITCODE){throw 'Worker build or upload failed'}
    if($Publish){
        $url=[regex]::Match(($captured -join " "),"https://"+$instance+'\.[a-zA-Z0-9-]+\.workers\.dev').Value
        if(!$url){throw 'Verify the workers.dev URL shown above'}
        if($DeviceFingerprint){$DeviceFingerprint|Set-Content -LiteralPath $bound -Encoding ascii}
        if($UseSetupKey -and (Test-Path $bound)){Remove-Item -LiteralPath $bound}
        $ready=$false
        for($i=0;$i -lt 50;$i++){
            try{
                $check=Invoke-RestMethod "$url/health" -TimeoutSec 8
                if($check.ready -and $check.service -eq 'dafeilong'){$ready=$true;break}
            }catch{}
            Start-Sleep -Seconds 3
        }
        if(!$ready){throw 'Public health check failed, do not pair yet'}
        foreach($apk in 'bridge.apk','practice.apk'){
            $got=Join-Path $vault "verify-$apk"
            Invoke-WebRequest "$url/$apk" -OutFile $got -TimeoutSec 300
            if((Get-FileHash $got).Hash -ne (Get-FileHash "../dist/$apk").Hash){throw 'Public APK checksum mismatch'}
            Remove-Item -LiteralPath $got
        }

        if($first -and !$key.StartsWith('DF1-')){
            $key | & node probe.mjs $url | Tee-Object -FilePath ../dist/relay-probe.json
            if($LASTEXITCODE){throw 'Published, but the simulated WebSocket probe did not pass'}
        }
        $url |Set-Content (Join-Path $vault 'url.txt') -Encoding ascii
        Write-Host "Controller: $url"
        Write-Host "APK: $url/bridge.apk"
        Write-Host "Optional practice: $url/practice.apk"
        if($key.StartsWith('DF1-')){Write-Host 'Phone enrollment configured. Authorize on the phone to test it.'}
        else{Write-Host 'Use tools/Deploy.ps1 -ShowSetup only in a private terminal.'}
    }
}finally{
    if(Test-Path $file){Remove-Item -LiteralPath $file}
    Pop-Location
}
