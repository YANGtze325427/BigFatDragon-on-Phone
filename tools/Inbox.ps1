param([switch]$ShowLogin,[switch]$ShowCloudflareLogin)
$ErrorActionPreference='Stop'
if($ShowCloudflareLogin){
    $cf=Import-Clixml (Join-Path (Split-Path $PSScriptRoot -Parent) '.private/Cloudflare.clixml')
    Write-Host 'https://dash.cloudflare.com/login'
    Write-Host $cf.UserName
    Write-Host $cf.GetNetworkCredential().Password
    return
}
$path=Join-Path (Split-Path $PSScriptRoot -Parent) '.private/Inbox.clixml'
$account=Import-Clixml $path
if($ShowLogin){
    Write-Host 'https://duckmail.sbs/zh'
    Write-Host $account.UserName
    Write-Host $account.GetNetworkCredential().Password
    return
}
$body=@{address=$account.UserName;password=$account.GetNetworkCredential().Password}|ConvertTo-Json
$auth=Invoke-RestMethod https://api.duckmail.sbs/token -Method Post -ContentType application/json -Body $body -TimeoutSec 12
$headers=@{Authorization="Bearer "+$auth.token}
$msgs=(Invoke-RestMethod https://api.duckmail.sbs/messages -Headers $headers -TimeoutSec 12).'hydra:member'
Write-Host "Messages: $($msgs.Count)"
$msgs | ForEach-Object { [PSCustomObject]@{From=$_.from.address;Subject=$_.subject;Date=$_.createdAt} }
