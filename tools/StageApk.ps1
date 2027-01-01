# The Android package stays signed as a single artifact. Only the static assets
# binding uses chunks. Deployment checks the reassembled public download.
$ErrorActionPreference='Stop'
$public=Join-Path (Split-Path $PSScriptRoot -Parent) 'relay/public'
foreach($name in 'bridge.apk','practice.apk'){
    $source=Get-Item -LiteralPath "dist/$name"
    $staged=Join-Path $public $name
    foreach($old in (Get-ChildItem -LiteralPath $public -File -Filter "$name.part*")){
        if($old.Name -match '^(bridge|practice)\.apk\.part[0-9]+$'){Remove-Item -LiteralPath $old.FullName}
    }
    $n=0
    if($source.Length -le 20MB){
        Copy-Item -LiteralPath $source.FullName -Destination $staged
    }else{
        if(Test-Path -LiteralPath $staged){Remove-Item -LiteralPath $staged}
        $reader=[IO.BinaryReader]::new($source.OpenRead())
        try{
            while($reader.BaseStream.Position -lt $source.Length){
                [IO.File]::WriteAllBytes("$staged.part$n",$reader.ReadBytes(20MB))
                $n++
            }
        }finally{$reader.Dispose()}
    }
    @{parts=$n;bytes=$source.Length}|ConvertTo-Json -Compress|Set-Content -LiteralPath "$staged.index" -Encoding ascii
}
Copy-Item dist/SHA256SUMS "$public/SHA256SUMS"
