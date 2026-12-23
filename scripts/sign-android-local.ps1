param([Parameter(Mandatory)][string]$ExpectedHash)
$ErrorActionPreference = 'Stop'
Set-Location (Split-Path -Parent $PSScriptRoot)
$Host.UI.RawUI.WindowTitle = 'Clusiv Space - Firma local de Android'
$apk = 'app\build\outputs\apk\release\app-release-unsigned.apk'
$signed = "builds\ClusivSpace-$($ExpectedHash.Substring(0,12)).apk"
$key = Join-Path $env:LOCALAPPDATA 'Clusiv Space\Signing\clusiv-space.p12'
$signer = Join-Path $env:ANDROID_HOME 'build-tools\36.0.0\lib\apksigner.jar'
$java = Join-Path $env:JAVA_HOME 'bin\java.exe'
$sha = [System.Security.Cryptography.SHA256]::Create()
$stream = [System.IO.File]::OpenRead((Resolve-Path $apk).Path)
try {
    $actual = [BitConverter]::ToString($sha.ComputeHash($stream)).Replace('-', '')
    if ($actual -ne $ExpectedHash) { throw 'El APK ha cambiado.' }
} finally {
    $stream.Dispose()
    $sha.Dispose()
}
$Host.UI.RawUI.WindowTitle = 'Clusiv Space - APK verificado - Firma'
Write-Host 'Clusiv Space | Firma local de Android' -ForegroundColor Cyan
Write-Host 'La clave solo se usara para firmar este APK. No se guardara en archivos.'
$secret = Read-Host 'Contrasena de firma de Clusiv Space' -AsSecureString
try {
    if ($secret.Length -eq 0) { throw 'Cancelado' }
    $env:CLUSIV_SIGN_PASSWORD = [System.Net.NetworkCredential]::new('', $secret).Password
    & $java -jar $signer sign --ks $key --ks-type PKCS12 --ks-pass env:CLUSIV_SIGN_PASSWORD --key-pass env:CLUSIV_SIGN_PASSWORD --v4-signing-enabled false --out $signed $apk
    if ($LASTEXITCODE -ne 0) { throw 'No se pudo firmar el APK.' }
} finally {
    $env:CLUSIV_SIGN_PASSWORD = $null
    $secret.Dispose()
}
Write-Host 'Firma completada.' -ForegroundColor Green
Start-Sleep -Seconds 2
