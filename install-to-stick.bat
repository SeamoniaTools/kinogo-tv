@echo off
chcp 65001 >nul
set ADB="F:\Antigravity ADD\platform-tools\adb.exe"
set APK="F:\Antigravity Projects\kinogo-tv\KinogoTV-v1.0.0.apk"

echo ============================================
echo   Установка Kinogo TV на Xiaomi Mi TV Stick
echo ============================================
set /p STICK_IP="Введите IP-адрес Xiaomi Stick (например 192.168.1.50): "

if "%STICK_IP%"=="" (
    echo IP не указан. Пробую установить на уже подключенное ADB-устройство...
) else (
    %ADB% connect %STICK_IP%:5555
)

echo.
echo Устанавливаю KinogoTV-v1.0.0.apk ...
%ADB% install -r %APK%
echo.
pause
