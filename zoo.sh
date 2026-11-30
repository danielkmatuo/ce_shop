#!/usr/bin/env bash

set -e

if [ -z "$ZK_HOME" ] || [ ! -d "$ZK_HOME/lib" ]; then
    echo "Please configure ZK_HOME."
    exit 1
fi

# Create a temporary runtime directory
ZK_DIR=$(mktemp -d)

trap 'rm -rf "$ZK_DIR"' EXIT

mkdir "$ZK_DIR/data"

# Generate ZooKeeper configuration
cat > "$ZK_DIR/zoo.cfg" <<EOF
tickTime=2000
dataDir=$ZK_DIR/data
clientPort=2181
clientPortAddress=127.0.0.1
admin.enableServer=false
EOF

echo "ZooKeeper data directory: $ZK_DIR/data"

# Start ZooKeeper
java -cp "$ZK_HOME/lib/*:$ZK_HOME/conf" \
    org.apache.zookeeper.server.quorum.QuorumPeerMain \
    "$ZK_DIR/zoo.cfg"
