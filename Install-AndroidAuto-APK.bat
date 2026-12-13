@echo off
setlocal EnableExtensions

set "SCRIPT_DIR=%~dp0"
set "ADB_BIN="
if not defined ADB_LIBUSB set "ADB_LIBUSB=0"

if not defined JAVA_HOME (
    if exist "C:\Program Files\Android\Android Studio\jbr\bin\java.exe" (
        set "JAVA_HOME=C:\Program Files\Android\Android Studio\jbr"
        set "PATH=C:\Program Files\Android\Android Studio\jbr\bin;%PATH%"
    )
)

where adb.exe >nul 2>nul
if %ERRORLEVEL% EQU 0 (
    for /f "delims=" %%I in ('where adb.exe') do (
        if not defined ADB_BIN set "ADB_BIN=%%I"
    )
)

if not defined ADB_BIN (
    if exist "%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe" (
        set "ADB_BIN=%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe"
    )
)

if not defined ADB_BIN (
    echo [ERROR] adb.exe not found in PATH or "%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe".
    exit /b 1
)

echo [1/3] Building CarHub debug APK...
call "%SCRIPT_DIR%gradlew.bat" assembleDebug
if %ERRORLEVEL% NEQ 0 (
    echo [ERROR] Gradle assembleDebug failed.
    exit /b %ERRORLEVEL%
)

echo [2/3] Checking connected ADB devices...
"%ADB_BIN%" devices

echo [3/3] Installing APK with Play Store installer attribution for Android Auto / Xlink...
"%ADB_BIN%" install -r -i "com.android.vending" "%SCRIPT_DIR%app\build\outputs\apk\debug\app-debug.apk"
if %ERRORLEVEL% NEQ 0 (
    echo [ERROR] adb install failed. Make sure your device is unlocked and USB debugging is enabled.
    exit /b %ERRORLEVEL%
)

echo [OK] CarHub installed with com.android.vending attribution.
endlocal
