@echo off
setlocal

cd /d "%~dp0"

set "BUILD_DIR=%TEMP%\ce_shop_client_%RANDOM%_%RANDOM%"
mkdir "%BUILD_DIR%" || exit /b 1

javac -d "%BUILD_DIR%" ^
      -sourcepath src ^
      src\client\ShopClient.java

set "RESULT=%ERRORLEVEL%"
if not "%RESULT%"=="0" goto cleanup

java -cp "%BUILD_DIR%" ^
     client.ShopClient %*

set "RESULT=%ERRORLEVEL%"

:cleanup
rmdir /s /q "%BUILD_DIR%"
exit /b %RESULT%
