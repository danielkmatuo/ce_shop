#!/usr/bin/env bash

set -e

cd "$(dirname "$0")"

if [ -z "$ZK_HOME" ] || [ ! -d "$ZK_HOME/lib" ]; then
    echo "Please configure ZK_HOME."
    exit 1
fi

BUILD_DIR=$(mktemp -d)

trap 'rm -rf "$BUILD_DIR"' EXIT

javac -cp "$ZK_HOME/lib/*" \
      -d "$BUILD_DIR" \
      -sourcepath src \
      src/server/ShopServer.java

java -cp "$BUILD_DIR:$ZK_HOME/lib/*" \
     -Dlogback.configurationFile=conf/logback.xml \
     -Djava.rmi.server.hostname=localhost \
     server.ShopServer "$@"
