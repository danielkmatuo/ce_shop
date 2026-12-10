@echo off
setlocal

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

set "ZK_DIR=%TEMP%\ce_shop_zk_%RANDOM%_%RANDOM%"

mkdir "%ZK_DIR%\data" || exit /b 1

pushd "%ZK_DIR%" || exit /b 1

(
    echo tickTime=2000
    echo dataDir=data
    echo clientPort=2181
    echo clientPortAddress=127.0.0.1
    echo admin.enableServer=false
) > zoo.cfg

echo ZooKeeper data directory: %ZK_DIR%\data

java -cp "%ZK_HOME%\lib\*;%ZK_HOME%\conf" ^
    org.apache.zookeeper.server.quorum.QuorumPeerMain ^
    zoo.cfg

set "RESULT=%ERRORLEVEL%"

popd
rmdir /s /q "%ZK_DIR%"

exit /b %RESULT%
