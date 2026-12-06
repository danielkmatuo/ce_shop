@echo off
setlocal

cd /d "%~dp0"

if not defined ZK_HOME (
    echo Please configure ZK_HOME.
    exit /b 1
)

if not exist "%ZK_HOME%\lib\" (
    echo Invalid ZooKeeper installation.
    exit /b 1
)

set "BUILD_DIR=%TEMP%\ce_shop_server_%RANDOM%_%RANDOM%"
mkdir "%BUILD_DIR%" || exit /b 1

javac -cp "%ZK_HOME%\lib\*" ^
      -d "%BUILD_DIR%" ^
      -sourcepath src ^
      src\server\ShopServer.java

set "RESULT=%ERRORLEVEL%"
if not "%RESULT%"=="0" goto cleanup

java -cp "%BUILD_DIR%;%ZK_HOME%\lib\*" ^
     -Dlogback.configurationFile=conf/logback.xml ^
     -Djava.rmi.server.hostname=localhost ^
     server.ShopServer %*

set "RESULT=%ERRORLEVEL%"

:cleanup
rmdir /s /q "%BUILD_DIR%"
exit /b %RESULT%
