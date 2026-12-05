@echo off
setlocal enabledelayedexpansion
title WebCar2 - Simulador Android Auto
chcp 65001 >nul 2>&1

set "SDK=%LOCALAPPDATA%\Android\Sdk"
set "ANDROID_SDK_ROOT=%SDK%"
set "ADB=%SDK%\platform-tools\adb.exe"
set "EMULATOR=%SDK%\emulator\emulator.exe"
set "DHU=%SDK%\extras\google\auto\desktop-head-unit.exe"
set "PROJECT_DIR=%~dp0"
set "APK=%PROJECT_DIR%app\build\outputs\apk\release\app-release.apk"
set "GEARHEAD_DIR=%PROJECT_DIR%gearhead"
set "AA_APKM=%GEARHEAD_DIR%\android-auto.apkm"
set "PACKAGE=com.kododake.aabrowser"
set "ACTIVITY=%PACKAGE%/.MainActivity"

echo ============================================
echo   WebCar2 - Simulador Android Auto
echo ============================================
echo.
echo   Escull el mode de test:
echo.
echo   [1] Emulador mobil + DHU
echo       Arrenca emulador Pixel_7a, sideloadeja
echo       Android Auto real i connecta el DHU.
echo.
echo   [2] Mobil fisic + DHU
echo       Necessites un mobil Android connectat
echo       per USB amb Android Auto instal-lat.
echo.
echo   [3] Emulador Automotive OS
echo       L'emulador ES la pantalla del cotxe.
echo       No necessita mobil ni DHU.
echo.
echo   [4] Rebuild rapid + DHU
echo       Compila, reinstal-la i relanca el DHU.
echo       (Emulador ja en marxa, AA ja configurat)
echo.
set /p MODE="   Opcio (1, 2, 3 o 4): "

if "%MODE%"=="1" goto :mode_emulator
if "%MODE%"=="2" goto :mode_phone
if "%MODE%"=="3" goto :mode_automotive
if "%MODE%"=="4" goto :mode_rebuild
echo ERROR: Opcio no valida.
goto :error

:: ==========================================
:: MODE 1: Emulador mobil + DHU (sideload AA)
:: ==========================================
:mode_emulator
set "AVD_PHONE=Pixel_7a"
echo.
echo ============================================
echo   Mode: Emulador mobil + Desktop Head Unit
echo   (Sideload d'Android Auto real)
echo ============================================
echo.

:: Step 1: Verify tools
echo [1/8] Verificant eines...
if not exist "%ADB%" (
    echo ERROR: ADB no trobat a %ADB%
    goto :error
)
if not exist "%EMULATOR%" (
    echo ERROR: Emulador no trobat a %EMULATOR%
    goto :error
)
if not exist "%DHU%" (
    echo ERROR: DHU no trobat a %DHU%
    echo       Instal-la'l: sdkmanager "extras;google;auto"
    goto :error
)
echo       OK - Eines trobades.
echo.

:: Step 2: Start phone emulator
echo [2/8] Iniciant emulador %AVD_PHONE%...
"%ADB%" devices 2>nul | findstr /r "emulator-[0-9]" >nul 2>&1
if %errorlevel% equ 0 (
    echo       Emulador ja en execucio.
) else (
    echo       Arrencant emulador...
    start "" "%EMULATOR%" -avd %AVD_PHONE% -gpu auto

    echo       Esperant que l'emulador arrenqui...
    :wait_emu_boot
    timeout /t 3 /nobreak >nul
    "%ADB%" devices 2>nul | findstr /r "emulator-[0-9]" >nul 2>&1
    if !errorlevel! neq 0 (
        echo       ...encara arrencant...
        goto :wait_emu_boot
    )

    echo       Esperant boot complet...
    :wait_emu_boot_complete
    timeout /t 3 /nobreak >nul
    for /f "tokens=*" %%i in ('"%ADB%" -e shell getprop sys.boot_completed 2^>nul') do set "BOOT=%%i"
    if not "!BOOT!"=="1" (
        echo       ...encara arrencant SO...
        goto :wait_emu_boot_complete
    )
    timeout /t 5 /nobreak >nul
)
echo       OK - Emulador llest.
echo.

:: Step 3: Sideload real Android Auto (if stub)
echo [3/8] Verificant Android Auto...
set "AA_IS_STUB=0"
for /f "tokens=*" %%v in ('"%ADB%" -e shell "dumpsys package com.google.android.projection.gearhead | grep versionName" 2^>nul') do (
    set "AA_LINE=%%v"
    echo %%v | findstr "stub" >nul 2>&1
    if !errorlevel! equ 0 set "AA_IS_STUB=1"
)
:: Also check version code - real AA has versionCode > 100000000
for /f "tokens=*" %%v in ('"%ADB%" -e shell "dumpsys package com.google.android.projection.gearhead | grep versionCode | head -1" 2^>nul') do (
    echo %%v | findstr "versionCode=1254" >nul 2>&1
    if !errorlevel! equ 0 set "AA_IS_STUB=1"
)

if "!AA_IS_STUB!"=="1" (
    echo       AA stub detectat. Instal-lant AA real...
    if not exist "%GEARHEAD_DIR%\base.apk" (
        echo       Extraient split APKs del bundle...
        if not exist "%AA_APKM%" (
            echo ERROR: No s'ha trobat el bundle d'Android Auto!
            echo       Descarrega l'APKM d'APKMirror ^(arm64-v8a, Android 12L+^)
            echo       i posa'l a: %AA_APKM%
            echo       URL: https://www.apkmirror.com/apk/google-inc/android-auto/
            goto :error
        )
        copy "%AA_APKM%" "%GEARHEAD_DIR%\android-auto.zip" >nul
        powershell -Command "Expand-Archive -Path '%GEARHEAD_DIR%\android-auto.zip' -DestinationPath '%GEARHEAD_DIR%' -Force" 2>nul
        del "%GEARHEAD_DIR%\android-auto.zip" >nul 2>&1
    )
    :: Detect architecture: use arm64 if available, fallback to x86_64
    set "ARCH_APK="
    if exist "%GEARHEAD_DIR%\split_config.arm64_v8a.apk" set "ARCH_APK=%GEARHEAD_DIR%\split_config.arm64_v8a.apk"
    if exist "%GEARHEAD_DIR%\split_config.x86_64.apk" set "ARCH_APK=%GEARHEAD_DIR%\split_config.x86_64.apk"
    if not defined ARCH_APK (
        echo ERROR: No s'ha trobat cap split APK d'arquitectura!
        goto :error
    )
    "%ADB%" -e install-multiple "%GEARHEAD_DIR%\base.apk" "!ARCH_APK!" "%GEARHEAD_DIR%\split_config.en.apk" "%GEARHEAD_DIR%\split_config.xxhdpi.apk"
    if !errorlevel! neq 0 (
        echo ERROR: La instal-lacio d'Android Auto ha fallat!
        goto :error
    )
    echo       OK - Android Auto real instal-lat.
) else (
    echo       OK - Android Auto real ja instal-lat.
)
echo.

:: Step 4: Build APK
echo [4/8] Compilant WebCar2 APK...
pushd "%PROJECT_DIR%"
call gradlew.bat assembleRelease --console=plain -q
if %errorlevel% neq 0 (
    echo ERROR: La compilacio ha fallat!
    popd
    goto :error
)
popd
echo       OK - APK compilat.
echo.

:: Step 5: Install WebCar2
echo [5/8] Instal-lant WebCar2 a l'emulador...
if not exist "%APK%" (
    echo       APK release no trobat, buscant debug...
    set "APK=%PROJECT_DIR%app\build\outputs\apk\debug\app-debug.apk"
)
if not exist "%APK%" (
    echo ERROR: No s'ha trobat cap APK compilat!
    goto :error
)
"%ADB%" -e uninstall %PACKAGE% >nul 2>&1
"%ADB%" -e install -g "%APK%"
if %errorlevel% neq 0 (
    echo ERROR: La instal-lacio de WebCar2 ha fallat!
    goto :error
)
echo       OK - WebCar2 instal-lat.

:: Grant permissions
"%ADB%" -e shell pm grant %PACKAGE% android.permission.RECORD_AUDIO 2>nul
"%ADB%" -e shell pm grant %PACKAGE% android.permission.CAMERA 2>nul
"%ADB%" -e shell pm grant %PACKAGE% android.permission.ACCESS_FINE_LOCATION 2>nul
"%ADB%" -e shell pm grant %PACKAGE% android.permission.ACCESS_COARSE_LOCATION 2>nul
echo       OK - Permisos concedits.
echo.

:: Step 6: Enable developer mode and start head unit server
echo [6/8] Configurant Android Auto developer mode...

:: Enable developer mode via global setting (works for AA 12+)
"%ADB%" -e shell settings put global android_auto_developer_mode 1 >nul 2>&1

:: Start head unit server directly via broadcast (no UI interaction needed)
echo       Iniciant Head Unit Server via broadcast...
"%ADB%" -e shell am broadcast -a com.google.android.gms.car.headunit.HU_SERVER_START -n com.google.android.projection.gearhead/.discovery.cups.CupsReceiver >nul 2>&1
timeout /t 3 /nobreak >nul

:: Verify port 5277 is listening
set "HU_OK=0"
for /f "tokens=*" %%p in ('"%ADB%" -e shell "ss -tlnp 2>/dev/null | grep 5277" 2^>nul') do set "HU_OK=1"
if "!HU_OK!"=="0" (
    echo       Primer intent fallat, reintentant...
    :: Try the foreground service approach as fallback
    "%ADB%" -e shell am start-foreground-service -a com.google.android.projection.gearhead.service.BIND -n "com.google.android.projection.gearhead/.companion.projection.ProjectionService" 2>nul
    timeout /t 3 /nobreak >nul
    for /f "tokens=*" %%p in ('"%ADB%" -e shell "ss -tlnp 2>/dev/null | grep 5277" 2^>nul') do set "HU_OK=1"
)
if "!HU_OK!"=="0" (
    echo       AVIS: Port 5277 no detectat. Pot ser cal activar manualment:
    echo       1. A l'emulador, obre Android Auto
    echo       2. Fes scroll fins a la versio i toca 10 vegades
    echo       3. Al menu de 3 punts tria "Start head unit server"
    echo       Prem una tecla quan estigui llest...
    pause >nul
) else (
    echo       OK - Head unit server actiu al port 5277.
)
echo.

:: Step 7: Port forward
echo [7/8] Port forwarding...
"%ADB%" -e forward tcp:5277 tcp:5277
if %errorlevel% neq 0 (
    echo WARN: Port forwarding ha fallat, reintentant...
    timeout /t 2 /nobreak >nul
    "%ADB%" -e forward tcp:5277 tcp:5277
)
echo       OK - Port 5277 redirigit.
echo.

:: Step 8: Start DHU
echo [8/8] Iniciant Desktop Head Unit (DHU)...
echo.
echo ============================================
echo   DHU s'obrira ara. Controls:
echo   - Clic = Touch/Tap
echo   - Clic + arrossegar = Scroll
echo   - Roda ratoli = Scroll vertical
echo   - Tanca DHU per sortir
echo.
echo   NOTA: Si la pantalla diu "waiting for
echo   phone", ves a l'emulador i al menu de
echo   3 punts d'AA tria "Start head unit server"
echo ============================================
echo.

start "" /wait "%DHU%"

echo.
echo   Sessio DHU finalitzada.
goto :end

:: ==========================================
:: MODE 2: Physical phone + DHU
:: ==========================================
:mode_phone
echo.
echo ============================================
echo   Mode: Mobil fisic + Desktop Head Unit
echo ============================================
echo.

:: Step 1: Verify tools
echo [1/6] Verificant eines...
if not exist "%ADB%" (
    echo ERROR: ADB no trobat a %ADB%
    goto :error
)
if not exist "%DHU%" (
    echo ERROR: DHU no trobat a %DHU%
    echo       Instal-la'l: sdkmanager "extras;google;auto"
    goto :error
)
echo       OK - Eines trobades.
echo.

:: Step 2: Check phone is connected
echo [2/6] Buscant mobil connectat...
set "DEVICE_FOUND="
for /f "tokens=1,2" %%a in ('"%ADB%" devices 2^>nul ^| findstr /v "List attached"') do (
    if "%%b"=="device" (
        echo %%a | findstr /v "emulator-" >nul 2>&1
        if !errorlevel! equ 0 (
            set "DEVICE_FOUND=%%a"
        )
    )
)
if not defined DEVICE_FOUND (
    echo ERROR: No s'ha trobat cap mobil connectat!
    echo       1. Connecta el mobil per USB
    echo       2. Activa "Depuracio USB" al mobil
    echo       3. Accepta el dialeg de confianca al mobil
    goto :error
)
echo       OK - Mobil trobat: %DEVICE_FOUND%
echo.

:: Step 3: Build APK
echo [3/6] Compilant APK...
pushd "%PROJECT_DIR%"
call gradlew.bat assembleRelease --console=plain -q
if %errorlevel% neq 0 (
    echo ERROR: La compilacio ha fallat!
    popd
    goto :error
)
popd
echo       OK - APK compilat.
echo.

:: Step 4: Install APK
echo [4/6] Instal-lant APK al mobil...
if not exist "%APK%" (
    echo       APK release no trobat, buscant debug...
    set "APK=%PROJECT_DIR%app\build\outputs\apk\debug\app-debug.apk"
)
if not exist "%APK%" (
    echo ERROR: No s'ha trobat cap APK compilat!
    goto :error
)
"%ADB%" -s %DEVICE_FOUND% uninstall %PACKAGE% >nul 2>&1
"%ADB%" -s %DEVICE_FOUND% install -g "%APK%"
if %errorlevel% neq 0 (
    echo ERROR: La instal-lacio ha fallat!
    goto :error
)
echo       OK - APK instal-lat.

:: Grant permissions
"%ADB%" -s %DEVICE_FOUND% shell pm grant %PACKAGE% android.permission.RECORD_AUDIO 2>nul
"%ADB%" -s %DEVICE_FOUND% shell pm grant %PACKAGE% android.permission.CAMERA 2>nul
"%ADB%" -s %DEVICE_FOUND% shell pm grant %PACKAGE% android.permission.ACCESS_FINE_LOCATION 2>nul
"%ADB%" -s %DEVICE_FOUND% shell pm grant %PACKAGE% android.permission.ACCESS_COARSE_LOCATION 2>nul
echo       OK - Permisos concedits.
echo.

:: Step 5: Configure AA and start head unit server
echo [5/6] Configurant Android Auto...

:: Check Android Auto is installed
"%ADB%" -s %DEVICE_FOUND% shell pm list packages 2>nul | findstr "gearhead" >nul 2>&1
if %errorlevel% neq 0 (
    echo ERROR: Android Auto no esta instal-lat al mobil!
    echo       Instal-la'l des del Play Store.
    goto :error
)

:: Check it's not a stub
for /f "tokens=*" %%v in ('"%ADB%" -s %DEVICE_FOUND% shell "dumpsys package com.google.android.projection.gearhead | grep versionName" 2^>nul') do set "AA_VER=%%v"
echo %AA_VER% | findstr "stub" >nul 2>&1
if %errorlevel% equ 0 (
    echo ERROR: Android Auto es una versio stub ^(no funcional^).
    echo       Necessites un mobil real amb AA del Play Store.
    goto :error
)
echo       AA versio: %AA_VER%

:: Start head unit server
"%ADB%" -s %DEVICE_FOUND% shell am start-foreground-service -a com.google.android.projection.gearhead.service.BIND -n com.google.android.projection.gearhead/.companion.projection.ProjectionService 2>nul

:: Port forward
"%ADB%" -s %DEVICE_FOUND% forward tcp:5277 tcp:5277
if %errorlevel% neq 0 (
    echo WARN: Port forwarding ha fallat, reintentant...
    timeout /t 2 /nobreak >nul
    "%ADB%" -s %DEVICE_FOUND% forward tcp:5277 tcp:5277
)

:: Launch WebCar2 on the phone
"%ADB%" -s %DEVICE_FOUND% shell am start -n %ACTIVITY% 2>nul
echo       OK - Servidor configurat.
echo.

:: Step 6: Start DHU
echo [6/6] Iniciant Desktop Head Unit (DHU)...
echo.
echo ============================================
echo   DHU s'obrira ara. Controls:
echo   - Clic = Touch/Tap
echo   - Clic + arrossegar = Scroll
echo   - Roda ratoli = Scroll vertical
echo   - Tanca DHU per sortir
echo ============================================
echo.

start "" /wait "%DHU%"

echo.
echo   Sessio DHU finalitzada.
goto :end

:: ==========================================
:: MODE 3: Automotive OS emulator
:: ==========================================
:mode_automotive
set "AVD=Automotive_Car"
echo.
echo ============================================
echo   Mode: Emulador Android Automotive OS
echo   (L'emulador ES la pantalla del cotxe)
echo ============================================
echo.

:: Step 1: Verify tools
echo [1/5] Verificant eines...
if not exist "%ADB%" (
    echo ERROR: ADB no trobat a %ADB%
    goto :error
)
if not exist "%EMULATOR%" (
    echo ERROR: Emulador no trobat a %EMULATOR%
    goto :error
)
echo       OK - Eines trobades.
echo.

:: Step 2: Start Automotive emulator
echo [2/5] Iniciant emulador Automotive (%AVD%)...
"%ADB%" devices 2>nul | findstr /r "emulator-[0-9]" >nul 2>&1
if %errorlevel% equ 0 (
    echo       Emulador ja en execucio.
) else (
    echo       Arrencant emulador Automotive...
    start "" "%EMULATOR%" -avd %AVD% -gpu auto

    echo       Esperant que l'emulador arrenqui...
    :wait_boot
    timeout /t 3 /nobreak >nul
    "%ADB%" devices 2>nul | findstr /r "emulator-[0-9]" >nul 2>&1
    if !errorlevel! neq 0 (
        echo       ...encara arrencant...
        goto :wait_boot
    )

    echo       Esperant boot complet...
    :wait_boot_complete
    timeout /t 3 /nobreak >nul
    for /f "tokens=*" %%i in ('"%ADB%" -e shell getprop sys.boot_completed 2^>nul') do set "BOOT=%%i"
    if not "!BOOT!"=="1" (
        echo       ...encara arrencant SO...
        goto :wait_boot_complete
    )
    timeout /t 8 /nobreak >nul
)
echo       OK - Emulador Automotive llest.
echo.

:: Step 3: Build APK
echo [3/5] Compilant APK...
pushd "%PROJECT_DIR%"
call gradlew.bat assembleRelease --console=plain -q
if %errorlevel% neq 0 (
    echo ERROR: La compilacio ha fallat!
    popd
    goto :error
)
popd
echo       OK - APK compilat.
echo.

:: Step 4: Install APK and grant permissions
echo [4/5] Instal-lant APK al emulador...
if not exist "%APK%" (
    echo       APK release no trobat, buscant debug...
    set "APK=%PROJECT_DIR%app\build\outputs\apk\debug\app-debug.apk"
)
if not exist "%APK%" (
    echo ERROR: No s'ha trobat cap APK compilat!
    goto :error
)
"%ADB%" -e uninstall %PACKAGE% >nul 2>&1
"%ADB%" -e install -g "%APK%"
if %errorlevel% neq 0 (
    echo ERROR: La instal-lacio ha fallat!
    goto :error
)
echo       OK - APK instal-lat.

"%ADB%" -e shell pm grant %PACKAGE% android.permission.RECORD_AUDIO 2>nul
"%ADB%" -e shell pm grant %PACKAGE% android.permission.CAMERA 2>nul
"%ADB%" -e shell pm grant %PACKAGE% android.permission.ACCESS_FINE_LOCATION 2>nul
"%ADB%" -e shell pm grant %PACKAGE% android.permission.ACCESS_COARSE_LOCATION 2>nul
echo       OK - Permisos concedits.
echo.

:: Step 5: Launch WebCar2
echo [5/5] Llancant WebCar2 a la pantalla del cotxe...
"%ADB%" -e shell am start-activity -n %ACTIVITY% 2>nul
echo       OK - WebCar2 llancat!
echo.
echo ============================================
echo   L'emulador Automotive ES la pantalla del
echo   cotxe. Interactua directament amb ell:
echo.
echo   - Clic = Touch/Tap
echo   - Clic + arrossegar = Scroll
echo   - Busca "WebCar2" al launcher del cotxe
echo     si no s'obre automaticament
echo ============================================
goto :end

:: ==========================================
:: MODE 4: Rebuild rapid + relancar DHU
:: ==========================================
:mode_rebuild
echo.
echo ============================================
echo   Mode: Rebuild rapid + DHU
echo   (Compila, reinstal-la i relanca DHU)
echo ============================================
echo.

:: Verify emulator is running
echo [1/4] Verificant emulador...
"%ADB%" devices 2>nul | findstr /r "emulator-[0-9]" >nul 2>&1
if %errorlevel% neq 0 (
    echo ERROR: No hi ha cap emulador en marxa!
    echo       Usa l'opcio 1 per arrencar-lo tot des de zero.
    goto :error
)
echo       OK - Emulador detectat.
echo.

:: Build
echo [2/4] Compilant WebCar2 APK...
pushd "%PROJECT_DIR%"
call gradlew.bat assembleDebug --console=plain -q
if %errorlevel% neq 0 (
    echo ERROR: La compilacio ha fallat!
    popd
    goto :error
)
popd
set "APK=%PROJECT_DIR%app\build\outputs\apk\debug\app-debug.apk"
echo       OK - APK compilat.
echo.

:: Reinstall
echo [3/4] Reinstal-lant WebCar2...
"%ADB%" -e uninstall %PACKAGE% >nul 2>&1
"%ADB%" -e install -g "%APK%"
if %errorlevel% neq 0 (
    echo ERROR: La instal-lacio ha fallat!
    goto :error
)
"%ADB%" -e shell pm grant %PACKAGE% android.permission.RECORD_AUDIO 2>nul
"%ADB%" -e shell pm grant %PACKAGE% android.permission.CAMERA 2>nul
"%ADB%" -e shell pm grant %PACKAGE% android.permission.ACCESS_FINE_LOCATION 2>nul
"%ADB%" -e shell pm grant %PACKAGE% android.permission.ACCESS_COARSE_LOCATION 2>nul
echo       OK - WebCar2 reinstal-lat amb permisos.
echo.

:: Port forward + HU Server + DHU
echo [4/4] Relancant DHU...
:: Kill any existing DHU
taskkill /F /IM "desktop-head-unit.exe" >nul 2>&1
timeout /t 2 /nobreak >nul

:: Start head unit server (required for DHU connection)
echo       Iniciant Head Unit Server...
"%ADB%" -e shell am broadcast -a com.google.android.gms.car.headunit.HU_SERVER_START -n com.google.android.projection.gearhead/.discovery.cups.CupsReceiver >nul 2>&1
timeout /t 3 /nobreak >nul

:: Verify HU server is listening
"%ADB%" -e shell ss -tlnp 2>nul | findstr "5277" >nul 2>&1
if %errorlevel% neq 0 (
    echo       AVIS: Port 5277 no detectat, intentant de nou...
    "%ADB%" -e shell am broadcast -a com.google.android.gms.car.headunit.HU_SERVER_START -n com.google.android.projection.gearhead/.discovery.cups.CupsReceiver >nul 2>&1
    timeout /t 3 /nobreak >nul
)
echo       Head Unit Server OK.

:: Port forward
"%ADB%" -e forward --remove-all >nul 2>&1
"%ADB%" -e forward tcp:5277 tcp:5277
echo       Port 5277 redirigit.
echo.
echo ============================================
echo   DHU s'obrira ara. Quan el tanquis,
echo   pots tornar a executar simulate.bat
echo   opcio 4 per un altre cicle rapid.
echo ============================================
echo.
start "" /wait "%DHU%"
echo.
echo   Sessio DHU finalitzada.
goto :end

:error
echo.
echo *** S'ha produit un error. Revisa els missatges anteriors. ***
echo.
pause
exit /b 1

:end
echo.
exit /b 0
