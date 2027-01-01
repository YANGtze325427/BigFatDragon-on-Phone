param([switch]$Offline,[switch]$NoTests)
$ErrorActionPreference='Stop'
Set-Location (Split-Path $PSScriptRoot -Parent)
if(!$env:ANDROID_HOME -or !$env:JAVA_HOME){throw 'Set ANDROID_HOME and JAVA_HOME'}
New-Item -ItemType Directory -Force .private,dist | Out-Null
if(!$env:BRIDGE_DEFAULT_ORIGIN -and (Test-Path .private/url.txt)){
    $env:BRIDGE_DEFAULT_ORIGIN=(Get-Content .private/url.txt -Raw).Trim()
    $localDefault=$true
}
$vault=Join-Path $PWD '.private'
if(!(Test-Path .private/controller.pin)){throw 'Restore the enrolled controller.pin for this release.'}
$ks=Join-Path $vault 'bridge.jks'
if(!(Test-Path $ks)){throw 'Restore the original release keystore.'}
$pass=Join-Path $vault 'sign-password.xml'
if(!(Test-Path $pass)){throw 'Signing password missing. Recover it without replacing the key.'}
$env:BRIDGE_SIGN_PASSWORD=[PSCredential]::new('sign',(Import-Clixml $pass)).GetNetworkCredential().Password
try{
    $buildArgs=@('-p','android','--console','plain',':app:assembleRelease',':practice:assembleRelease')
    if(!$NoTests){$buildArgs+=':app:testDebugUnitTest'}
    if($Offline){$buildArgs+='--offline'}
    & .\android\gradlew.bat @buildArgs
    if($LASTEXITCODE){throw 'Gradle failed'}
    foreach($module in 'app','practice'){
        $name=if($module -eq 'app'){'bridge'}else{'practice'}
        $apk="android/$module/build/outputs/apk/release/$module-release.apk"
        & "$env:ANDROID_HOME\build-tools\36.0.0\apksigner.bat" verify --verbose --print-certs $apk
        if($LASTEXITCODE){throw 'APK verification failed'}
        Copy-Item $apk "dist/$name.apk"
    }
    Get-FileHash dist/bridge.apk,dist/practice.apk -Algorithm SHA256 | ForEach-Object {$_.Hash.ToLower()+'  '+(Split-Path $_.Path -Leaf)} | Set-Content dist/SHA256SUMS -Encoding ascii
    & "$PSScriptRoot/StageApk.ps1"
    Get-Content dist/SHA256SUMS
}finally{
    Remove-Item Env:\BRIDGE_SIGN_PASSWORD -ErrorAction SilentlyContinue
    if($localDefault){Remove-Item Env:\BRIDGE_DEFAULT_ORIGIN -ErrorAction SilentlyContinue}
}
