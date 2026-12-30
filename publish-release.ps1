param(
    [Parameter(Mandatory=$false)]
    [string]$Notes = "Облачное обновление Kinogo TV"
)

$ErrorActionPreference = "Stop"
$env:JAVA_HOME = "C:\Program Files\Microsoft\jdk-17.0.7.7-hotspot"
$env:ANDROID_HOME = "F:\Antigravity ADD\android-sdk"
$env:ANDROID_SDK_ROOT = "F:\Antigravity ADD\android-sdk"
$env:ANDROID_USER_HOME = "F:\Antigravity ADD\android-sdk\.android"
$env:GRADLE_USER_HOME = "F:\Antigravity ADD\gradle-cache"
$env:PATH = "$env:JAVA_HOME\bin;F:\Antigravity ADD\gh\bin;F:\Antigravity ADD\git\cmd;$env:PATH"

Set-Location "F:\Antigravity Projects\kinogo-tv"

# Extract versionName from app/build.gradle.kts
$gradleText = Get-Content "app\build.gradle.kts" -Raw
if ($gradleText -match 'versionName\s*=\s*"([^"]+)"') {
    $ver = $Matches[1]
} else {
    throw "Could not parse versionName from app/build.gradle.kts"
}
$tag = "v$ver"

Write-Host "=== Сборка Kinogo TV $tag ===" -ForegroundColor Cyan
& "F:\Antigravity ADD\gradle\gradle-8.7\bin\gradle.bat" assembleRelease --console=plain
& "F:\Antigravity ADD\gradle\gradle-8.7\bin\gradle.bat" --stop | Out-Null

$builtApk = "F:\Antigravity Projects\kinogo-tv\app\build\outputs\apk\release\app-release.apk"
$versionedApk = "F:\Antigravity Projects\kinogo-tv\KinogoTV-$tag.apk"
$latestFixedApk = "F:\Antigravity Projects\kinogo-tv\KinogoTV.apk"

Copy-Item -Path $builtApk -Destination $versionedApk -Force
Copy-Item -Path $builtApk -Destination $latestFixedApk -Force
Copy-Item -Path $builtApk -Destination "F:\Antigravity Projects\kinogo-tv\KinogoTV-v1.0.0.apk" -Force

Write-Host "=== Публикация релиза $tag на GitHub (SeamoniaTools/kinogo-tv) ===" -ForegroundColor Green
$prevPref = $ErrorActionPreference
$ErrorActionPreference = "Continue"
gh release view $tag --repo SeamoniaTools/kinogo-tv >$null 2>&1
$existsCode = $LASTEXITCODE
$ErrorActionPreference = $prevPref

if ($existsCode -eq 0) {
    gh release upload $tag $versionedApk $latestFixedApk --clobber --repo SeamoniaTools/kinogo-tv
} else {
    gh release create $tag $versionedApk $latestFixedApk --title "Kinogo TV $tag" --notes $Notes --repo SeamoniaTools/kinogo-tv
}

Write-Host "=== ГОТОВО! Все телевизоры получат обновление $tag автоматически ===" -ForegroundColor Green
Write-Host "Прямая ссылка на последний APK: https://github.com/SeamoniaTools/kinogo-tv/releases/latest/download/KinogoTV.apk"
