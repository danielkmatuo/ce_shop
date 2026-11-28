@echo off
setlocal

pushd "%~dp0" || exit /b 1

set "BUILD_DIR=%TEMP%\ce_shop-server-%RANDOM%-%RANDOM%"
set "RC=1"

mkdir "%BUILD_DIR%" || goto done

javac -d "%BUILD_DIR%" -sourcepath src src\server\TCPServer.java src\server\ClientHandler.java

if errorlevel 1 goto cleanup

java -cp "%BUILD_DIR%" server.TCPServer %*
set "RC=%ERRORLEVEL%"

:cleanup
rmdir /s /q "%BUILD_DIR%"

:done
popd
exit /b %RC%
