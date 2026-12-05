@echo off
setlocal EnableExtensions EnableDelayedExpansion

cd /d "%~dp0"

set "RELEASE_DIR=%~dp0..\Release"
set "VERSION_FILE=%~dp0version.properties"
set "BUILD_MODE=%~1"

if not defined BUILD_MODE set "BUILD_MODE=both"

if /I not "%BUILD_MODE%"=="both" if /I not "%BUILD_MODE%"=="debug" if /I not "%BUILD_MODE%"=="release" (
    echo Usage: build.bat [both^|debug^|release]
    exit /b 1
)

if not exist "gradlew.bat" (
    echo gradlew.bat was not found in %CD%
    exit /b 1
)

if not exist "%VERSION_FILE%" (
    > "%VERSION_FILE%" (
        echo VERSION_CODE=1
        echo VERSION_NAME=1.0.0
    )
)

if not exist "local.properties" (
    set "SDK_DIR=%ANDROID_HOME%"
    if not defined SDK_DIR set "SDK_DIR=%ANDROID_SDK_ROOT%"

    if not defined SDK_DIR (
        echo Android SDK path was not found.
        echo Set ANDROID_HOME or ANDROID_SDK_ROOT, or create local.properties manually.
        exit /b 1
    )

    set "ESCAPED_SDK_DIR=!SDK_DIR:\=\\!"
    > "local.properties" echo sdk.dir=!ESCAPED_SDK_DIR!
)

for /f "usebackq delims=" %%V in (`powershell -NoProfile -ExecutionPolicy Bypass -Command ^
    "$path = '%VERSION_FILE%';" ^
    "$props = @{};" ^
    "if (Test-Path $path) { Get-Content $path | ForEach-Object { if ($_ -match '^\s*([^#=]+?)\s*=\s*(.*)$') { $props[$matches[1]] = $matches[2].Trim() } } };" ^
    "$versionCode = if ($props.ContainsKey('VERSION_CODE')) { [int]$props['VERSION_CODE'] } else { 0 };" ^
    "$versionName = if ($props.ContainsKey('VERSION_NAME')) { $props['VERSION_NAME'] } else { '1.0.0' };" ^
    "$versionParts = $versionName -split '\.';" ^
    "if ($versionParts.Count -eq 0) { throw 'VERSION_NAME is empty.' }" ^
    "$lastIndex = $versionParts.Count - 1;" ^
    "$lastPart = [int]$versionParts[$lastIndex];" ^
    "$versionParts[$lastIndex] = [string]($lastPart + 1);" ^
    "$newVersionName = $versionParts -join '.';" ^
    "$newVersionCode = $versionCode + 1;" ^
    "Write-Output ($newVersionName + '|' + $newVersionCode)"`) do set "VERSION_RESULT=%%V"
if errorlevel 1 exit /b %errorlevel%

for /f "tokens=1,2 delims=|" %%A in ("%VERSION_RESULT%") do (
    set "CURRENT_VERSION_NAME=%%A"
    set "CURRENT_VERSION_CODE=%%B"
)

> "%VERSION_FILE%" (
    echo VERSION_CODE=!CURRENT_VERSION_CODE!
    echo VERSION_NAME=!CURRENT_VERSION_NAME!
)

echo Building version !CURRENT_VERSION_NAME! ^(code !CURRENT_VERSION_CODE!^)...

set "GRADLE_TASKS="
if /I "%BUILD_MODE%"=="both" set "GRADLE_TASKS=assembleDebug assembleRelease"
if /I "%BUILD_MODE%"=="debug" set "GRADLE_TASKS=assembleDebug"
if /I "%BUILD_MODE%"=="release" set "GRADLE_TASKS=assembleRelease"

call gradlew.bat %GRADLE_TASKS%
if errorlevel 1 exit /b %errorlevel%

if not exist "%RELEASE_DIR%" mkdir "%RELEASE_DIR%"

set "DEBUG_SOURCE_APK="
set "DEBUG_FILE_NAME="
set "DEBUG_STABLE_FILE_NAME=AABrowser-latest-debug.apk"
set "DEBUG_SIZE_BYTES="
set "DEBUG_UPDATED_UTC="

set "RELEASE_SOURCE_APK="
set "RELEASE_FILE_NAME="
set "RELEASE_STABLE_FILE_NAME=AABrowser-latest-release.apk"
set "RELEASE_SIZE_BYTES="
set "RELEASE_UPDATED_UTC="

if /I "%BUILD_MODE%"=="both" call :publish_variant debug "app\build\outputs\apk\debug\app-debug.apk" "app\build\renamedApks\debug" "%DEBUG_STABLE_FILE_NAME%"
if /I "%BUILD_MODE%"=="debug" call :publish_variant debug "app\build\outputs\apk\debug\app-debug.apk" "app\build\renamedApks\debug" "%DEBUG_STABLE_FILE_NAME%"
if errorlevel 1 exit /b %errorlevel%

if /I "%BUILD_MODE%"=="both" call :publish_variant release "app\build\outputs\apk\release\app-release.apk" "app\build\renamedApks\release" "%RELEASE_STABLE_FILE_NAME%"
if /I "%BUILD_MODE%"=="release" call :publish_variant release "app\build\outputs\apk\release\app-release.apk" "app\build\renamedApks\release" "%RELEASE_STABLE_FILE_NAME%"
if errorlevel 1 exit /b %errorlevel%

powershell -NoProfile -ExecutionPolicy Bypass -Command ^
    "$payload = [ordered]@{ generatedAtUtc = [DateTime]::UtcNow.ToString('o'); builds = [ordered]@{} };" ^
    "if ($env:DEBUG_SOURCE_APK) { $payload.builds.debug = [ordered]@{ variant = 'debug'; fileName = $env:DEBUG_FILE_NAME; stableFileName = $env:DEBUG_STABLE_FILE_NAME; sizeBytes = [Int64]$env:DEBUG_SIZE_BYTES; lastUpdatedUtc = $env:DEBUG_UPDATED_UTC } }" ^
    "if ($env:RELEASE_SOURCE_APK) { $payload.builds.release = [ordered]@{ variant = 'release'; fileName = $env:RELEASE_FILE_NAME; stableFileName = $env:RELEASE_STABLE_FILE_NAME; sizeBytes = [Int64]$env:RELEASE_SIZE_BYTES; lastUpdatedUtc = $env:RELEASE_UPDATED_UTC } }" ^
    "$payload | ConvertTo-Json -Depth 4 | Set-Content -Encoding UTF8 (Join-Path (Resolve-Path '%RELEASE_DIR%') 'latest.json')"
if errorlevel 1 exit /b %errorlevel%

echo.
echo Published builds to %RELEASE_DIR%
exit /b 0

:publish_variant
set "VARIANT=%~1"
set "APK_PATH=%~2"
set "RENAMED_APK_DIR=%~3"
set "PUBLISHED_APK_NAME=%~4"

set "SOURCE_APK="
if exist "%RENAMED_APK_DIR%" (
    for %%F in ("%RENAMED_APK_DIR%\*.apk") do set "SOURCE_APK=%%~fF"
)
if not defined SOURCE_APK if exist "%APK_PATH%" set "SOURCE_APK=%APK_PATH%"

if defined SOURCE_APK (
    copy /Y "%SOURCE_APK%" "%RELEASE_DIR%\%PUBLISHED_APK_NAME%" >nul
    for %%F in ("%SOURCE_APK%") do (
        set "SOURCE_FILE_NAME=%%~nxF"
        set "SOURCE_SIZE_BYTES=%%~zF"
    )
    copy /Y "%SOURCE_APK%" "%RELEASE_DIR%\!SOURCE_FILE_NAME!" >nul

    for /f "usebackq delims=" %%T in (`powershell -NoProfile -ExecutionPolicy Bypass -Command "[DateTime]::UtcNow.ToString('o')"`) do set "UPDATED_UTC=%%T"

    set "%VARIANT%_SOURCE_APK=%SOURCE_APK%"
    set "%VARIANT%_FILE_NAME=!SOURCE_FILE_NAME!"
    set "%VARIANT%_SIZE_BYTES=!SOURCE_SIZE_BYTES!"
    set "%VARIANT%_UPDATED_UTC=!UPDATED_UTC!"

    if /I "%VARIANT%"=="debug" (
        set "DEBUG_SOURCE_APK=%SOURCE_APK%"
        set "DEBUG_FILE_NAME=!SOURCE_FILE_NAME!"
        set "DEBUG_SIZE_BYTES=!SOURCE_SIZE_BYTES!"
        set "DEBUG_UPDATED_UTC=!UPDATED_UTC!"
    )

    if /I "%VARIANT%"=="release" (
        set "RELEASE_SOURCE_APK=%SOURCE_APK%"
        set "RELEASE_FILE_NAME=!SOURCE_FILE_NAME!"
        set "RELEASE_SIZE_BYTES=!SOURCE_SIZE_BYTES!"
        set "RELEASE_UPDATED_UTC=!UPDATED_UTC!"
    )

    echo APK generated at %SOURCE_APK%
    echo APK published to %RELEASE_DIR%\%PUBLISHED_APK_NAME%
) else (
    echo Build finished for %VARIANT%, but no APK was found.
    echo Check %APK_PATH% and %RENAMED_APK_DIR%.
    exit /b 1
)

exit /b 0