@echo off
setlocal
cd /d "%~dp0"

set "WORK_DIR=%~dp0"
if "%WORK_DIR:~-1%"=="\" set "WORK_DIR=%WORK_DIR:~0,-1%"
set "TARGET_EXE=%WORK_DIR%\release\win-unpacked\CarHub.exe"
set "EXE_DIR=%WORK_DIR%\release\win-unpacked"
set "ICON_ICO=%WORK_DIR%\build\icon.ico"

if not exist "%TARGET_EXE%" (
    echo [Error] "%TARGET_EXE%" not found. Please run "npm run desktop:build" first.
    pause
    exit /b 1
)

powershell -NoProfile -ExecutionPolicy Bypass -Command ^
  "$desktop = [Environment]::GetFolderPath('Desktop');" ^
  "$shortcutPath = Join-Path $desktop 'CarHub.lnk';" ^
  "$shell = New-Object -ComObject WScript.Shell;" ^
  "$sc = $shell.CreateShortcut($shortcutPath);" ^
  "$sc.TargetPath = '%TARGET_EXE%';" ^
  "$sc.WorkingDirectory = '%EXE_DIR%';" ^
  "$sc.WindowStyle = 1;" ^
  "if (Test-Path '%ICON_ICO%') { $sc.IconLocation = '%ICON_ICO%'; } else { $sc.IconLocation = '%TARGET_EXE%,0'; }" ^
  "$sc.Description = 'CarHub — Vehicle Telemetry, TCO & Maintenance Suite';" ^
  "$sc.Save();" ^
  "Write-Host 'Created Desktop shortcut:' $shortcutPath -ForegroundColor Green"

if errorlevel 1 (
    echo [Error] Failed to create Desktop shortcut.
    pause
    exit /b 1
)

echo.
echo สร้างทางลัด "CarHub" บนหน้าจอ Desktop เรียบร้อยแล้ว!
echo.
pause
