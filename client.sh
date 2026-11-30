#!/usr/bin/env bash

set -e

cd "$(dirname "$0")"

BUILD_DIR=$(mktemp -d)

trap 'rm -rf "$BUILD_DIR"' EXIT

javac -d "$BUILD_DIR" \
      -sourcepath src \
      src/client/ShopClient.java

java -cp "$BUILD_DIR" \
     client.ShopClient "$@"
