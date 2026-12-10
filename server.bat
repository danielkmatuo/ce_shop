@echo off
setlocal

cd /d "%~dp0"

if defined ZK_HOME if not exist "%ZK_HOME:"=%\lib\zookeeper*.jar" set "ZK_HOME="
if not defined ZK_HOME (
    set "ZK_HOME=C:\temp\apache-zookeeper-3.9.7-bin"
    if defined ZK if exist "%ZK:"=%\lib\zookeeper*.jar" set "ZK_HOME=%ZK:"=%"
)
for %%D in ("%ZK_HOME:"=%") do set "ZK_HOME=%%~fD"

if not exist "%ZK_HOME%\lib\zookeeper*.jar" (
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
