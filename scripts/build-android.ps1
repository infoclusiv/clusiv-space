[CmdletBinding()]
param()
$ErrorActionPreference = 'Stop'
Set-Location (Split-Path -Parent $PSScriptRoot)

function Run-Checked {
    param([string]$Program, [string[]]$Arguments)
    & $Program @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Program failed (exit $LASTEXITCODE)" }
}

$java = 'java'
if ($env:JAVA_HOME) {
    $java = Join-Path $env:JAVA_HOME 'bin\java.exe'
}
if (-not (Get-Command $java -ErrorAction SilentlyContinue)) {
    throw 'Install JDK 17 or 21 and configure JAVA_HOME.'
}
$sdk = $env:ANDROID_HOME
if (-not $sdk) { $sdk = $env:ANDROID_SDK_ROOT }
if (-not $sdk -and $env:LOCALAPPDATA) {
    $sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk'
}
if (-not $sdk -or -not (Test-Path (Join-Path $sdk 'platforms\android-36.1\android.jar'))) {
    throw 'Android SDK Platform 36.1 is required. Configure ANDROID_HOME.'
}
$env:ANDROID_HOME = $sdk

foreach ($file in @('debug.keystore','app\google-services.json','gradle\wrapper\gradle-wrapper.jar')) {
    if (-not (Test-Path $file -PathType Leaf)) {
        throw "Missing $file. Keep local signing and Firebase configuration out of Git."
    }
}
$git = Get-Command git -ErrorAction Stop
Run-Checked -Program $git.Source -Arguments @('rev-parse','HEAD')
Run-Checked -Program $java -Arguments @('-version')
# The repository includes the wrapper JAR but not gradlew.bat.
Run-Checked -Program $java -Arguments @('-classpath','gradle\wrapper\gradle-wrapper.jar','org.gradle.wrapper.GradleWrapperMain',':app:testDebugUnitTest',':app:assembleDebug','--console=plain')
$apk = 'app\build\outputs\apk\debug\app-debug.apk'
if (-not (Test-Path $apk -PathType Leaf)) { throw 'Expected APK was not generated.' }
$signer = Get-ChildItem (Join-Path $sdk 'build-tools') -Recurse -Filter 'apksigner.bat' -ErrorAction Stop |
    Sort-Object FullName -Descending | Select-Object -First 1
if (-not $signer) { throw 'Install Android SDK Build Tools (apksigner missing).' }
Run-Checked -Program $signer.FullName -Arguments @('verify','--print-certs','-v',$apk)
Get-FileHash $apk -Algorithm SHA256
Write-Host "Build and Android unit tests passed. APK: $apk"
Write-Host 'No device installation, Firebase deployment, or emulator test was performed by this script.'
