@echo off
title Chay Bep Nha
echo Dang chay Bep Nha. Vui long cho...
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0Chay-Bep-Nha.ps1"
set "BEP_NHA_EXIT=%ERRORLEVEL%"
echo.
if "%BEP_NHA_EXIT%"=="0" (
    echo Da mo Bep Nha tren may ao. Nhin sang cua so Android Emulator.
) else (
    echo Khong khoi dong duoc. Xem loi phia tren.
)
pause
exit /b %BEP_NHA_EXIT%
