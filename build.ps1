# Builds the app with the toolchain in C:\development\android-toolchain.
#   .\build.ps1              tests + installable APK, copied to .\Radiators.apk
#   .\build.ps1 -Mock        separate test app that talks to tools\mock-tado instead of tado
#   .\build.ps1 -Install     also installs on the connected phone
param([switch]$Mock, [switch]$Install)
$ErrorActionPreference = 'Stop'
$tc = 'C:\development\android-toolchain'
$env:JAVA_HOME = "$tc\jdk-17.0.21.1+2"
$env:ANDROID_HOME = "$tc\sdk"
$env:GRADLE_USER_HOME = "$tc\gradle-home"
$gradle = "$tc\gradle-8.11.1\bin\gradle.bat"
$adb = "$tc\sdk\platform-tools\adb.exe"
Push-Location $PSScriptRoot
try {
    if ($Mock) {
        & $gradle ':app:assembleMock' '--console=plain'
        $apk = 'app\build\outputs\apk\mock\app-mock.apk'
    } else {
        & $gradle ':app:testDebugUnitTest' ':app:assembleRelease' '--console=plain'
        $apk = 'app\build\outputs\apk\release\app-release.apk'
    }
    if ($LASTEXITCODE -ne 0) { throw "Build failed ($LASTEXITCODE)" }
    if (-not $Mock) { Copy-Item $apk 'Radiators.apk' -Force; $apk = 'Radiators.apk' }
    Write-Host "Built $apk"
    if ($Install) { & $adb install -r $apk }
} finally { Pop-Location }
