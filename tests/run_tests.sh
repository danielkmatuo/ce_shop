#!/usr/bin/env bash
# Bash equivalent of run_tests.py. Run from anywhere: bash tests/run_tests.sh
set -Eeuo pipefail

ROOT=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
cd "$ROOT"
if [[ -z ${ZK_HOME:-} || ! -d $ZK_HOME/lib ]]; then
    echo 'Set ZK_HOME to an Apache ZooKeeper installation containing lib/.' >&2
    exit 1
fi
for cmd in java javac timeout mktemp grep find tail sleep; do
    command -v "$cmd" >/dev/null || { echo "Missing command: $cmd" >&2; exit 1; }
done
[[ -f src/server/ShopServer.java && -f tests/IntegrationTests.java ]] || {
    echo 'Place tests/ in the ce_shop repository root.' >&2; exit 1;
}
ZK_HOME=$(cd -- "$ZK_HOME" && pwd)
WORK=$(mktemp -d "${TMPDIR:-/tmp}/ce-shop-tests-XXXXXXXX")
BUILD=$WORK/classes
CP="$BUILD:$ZK_HOME/lib/*"
ZK_CP="$ZK_HOME/lib/*:$ZK_HOME/conf"
declare -A LIVE=()
declare -a LOGS=()
declare -A PORTS=()
PID= LOG= ADDRESS= PORT=

pass() { printf 'PASS: %s\n' "$*"; }
fail() { printf 'FAIL: %s\n' "$*" >&2; exit 1; }

# All tracked background jobs are direct JVM children of this runner.
stop() {
    local pid=$1 signal=${2:-TERM} end
    if [[ ${LIVE[$pid]+yes} ]]; then
        kill -s "$signal" "$pid" 2>/dev/null || true
        end=$((SECONDS + 8))
        while kill -0 "$pid" 2>/dev/null && (( SECONDS < end )); do sleep .1; done
        if kill -0 "$pid" 2>/dev/null; then kill -KILL "$pid" 2>/dev/null || true; fi
        wait "$pid" 2>/dev/null || true
        unset 'LIVE[$pid]'
    fi
}
cleanup() {
    local rc=$? pid log
    trap - EXIT
    trap '' INT TERM
    set +e
    for pid in "${!LIVE[@]}"; do stop "$pid"; done
    if (( rc != 0 )); then
        for log in "${LOGS[@]}"; do
            printf '\n--- %s (last 4000 bytes) ---\n' "${log##*/}" >&2
            tail -c 4000 "$log" >&2
            printf '\n' >&2
        done
    fi
    rm -rf -- "$WORK"
    exit "$rc"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

mkdir -p "$BUILD"
# Ask the OS for an available localhost port using the JDK we already require.
# Like the Python version, this releases the socket before the service binds.
cat > "$WORK/FreePort.java" <<'JAVA'
import java.net.*;
public final class FreePort {
    public static void main(String[] args) throws Exception {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            System.out.println(socket.getLocalPort());
        }
    }
}
JAVA

compile() {
    local -a sources=()
    mapfile -d '' -t sources < <(find src -type f -name '*.java' -print0)
    timeout -k 5s 60s javac -cp "$CP" -d "$BUILD" \
        "${sources[@]}" tests/IntegrationTests.java "$WORK/FreePort.java"
    pass 'application and test compilation'
}
free_port() {
    local candidate
    while :; do
        candidate=$(timeout -k 2s 10s java -cp "$BUILD" FreePort)
        if [[ ! ${PORTS[$candidate]+yes} ]]; then
            PORTS[$candidate]=1
            PORT=$candidate
            return
        fi
    done
}
open_port() {
    (exec 3<>"/dev/tcp/127.0.0.1/$1") 2>/dev/null
}
spawn() {
    local name=$1; shift
    LOG=$WORK/$name.log
    "$@" > "$LOG" 2>&1 &
    PID=$!
    LIVE[$PID]=1
    LOGS+=("$LOG")
}
wait_log() {
    local pid=$1 log=$2 text=$3 end=$((SECONDS + 25))
    while (( SECONDS < end )); do
        kill -0 "$pid" 2>/dev/null || fail "${log##*/} exited before: $text"
        if grep -Fq -- "$text" "$log"; then return; fi
        sleep .1
    done
    fail "timed out waiting for ${log##*/}: $text"
}
wait_exit() {
    # Sets EXIT_CODE to the child's actual exit status and removes it from LIVE.
    local pid=$1 limit=$2 end=$((SECONDS + $2))
    while kill -0 "$pid" 2>/dev/null; do
        (( SECONDS < end )) || fail "process $pid did not exit within ${limit}s"
        sleep .1
    done
    if wait "$pid"; then EXIT_CODE=0; else EXIT_CODE=$?; fi
    unset 'LIVE[$pid]'
}
start_zk() {
    local name=$1 runtime=$WORK/$1 end port
    mkdir -p "$runtime/data"
    free_port; port=$PORT
    cat > "$runtime/zoo.cfg" <<CFG
tickTime=2000
dataDir=$runtime/data
clientPort=$port
clientPortAddress=127.0.0.1
admin.enableServer=false
CFG
    spawn "$name" java -cp "$ZK_CP" org.apache.zookeeper.server.quorum.QuorumPeerMain "$runtime/zoo.cfg"
    end=$((SECONDS + 25))
    while (( SECONDS < end )); do
        kill -0 "$PID" 2>/dev/null || fail "$name exited unexpectedly"
        if open_port "$port"; then ADDRESS=127.0.0.1:$port; return; fi
        sleep .1
    done
    fail "timed out waiting for $name to listen"
}
start_server() {
    local name=$1; shift
    spawn "$name" java -cp "$CP" -Djava.rmi.server.hostname=127.0.0.1 server.ShopServer "$@"
}
java_test() {
    local limit=$1; shift
    local log=$WORK/test-$1.log
    LOGS+=("$log")
    timeout -k 5s "${limit}s" java -cp "$CP" IntegrationTests "$@" > "$log" 2>&1 || fail "Java test failed: $*"
    grep '^PASS:' "$log" || true
}
ready() {
    wait_log "$1" "$2" 'Shop server ready at port '
    java_test 15 probe "$3"
}
rejected() {
    local pid=$1 log=$2 message=$3
    wait_exit "$pid" 20
    if (( EXIT_CODE == 0 )) || ! grep -Fq -- "$message" "$log"; then
        fail "expected startup failure: $message"
    fi
    pass "startup rejects $message"
}
cli() {
    local port=$1 log=$WORK/cli.log expected count
    LOGS+=("$log")
    timeout -k 5s 40s java -cp "$CP" client.ShopClient "$address" > "$log" 2>&1 <<'COMMANDS' || fail 'CLI exited unsuccessfully'
LIST
GET 001
GET 999
GET abc
GET
BOGUS
CART
ADD 001
ADD 001
ADD 002
CART
REMOVE 001
CART
REMOVE 001
REMOVE 001
ADD 999
REMOVE 002
CART
EXIT
COMMANDS
    for expected in 'Keyboard' 'Mouse' 'Monitor' 'Product not found: 999' \
        'Product not found: abc' 'Usage: GET <id>' 'Unknown command.' \
        'Your cart is empty.' 'Product added.' 'Product removed.' '001 x2' '002 x1' \
        'Total: R$ 380.00' 'Total: R$ 230.00' 'Product is not in your cart.' 'Product not found.'; do
        grep -Fq -- "$expected" "$log" || fail "CLI missing output: $expected"
    done
    count=$(grep -Fc 'Your cart is empty.' "$log" || true)
    [[ $count == 2 ]] || fail 'CLI did not report an empty cart exactly twice'
    if grep -Fq 'Request failed:' "$log"; then fail 'CLI reported a remote request failure'; fi
    pass 'CLI commands, validation, displayed totals and EXIT'
}

run() {
    local zk1 zk2 address1 address port1 port_a port_b port_c a a_log b b_log c c_log owner successor successor_log failed failed_log root
    compile
    start_zk zk-single; zk1=$PID; address1=$ADDRESS
    free_port; port1=$PORT
    start_server single "$address1" "$port1"; a=$PID; a_log=$LOG
    ready "$a" "$a_log" "$port1"
    pass 'default one-server barrier'
    free_port; start_server zero "$address1" "$PORT" 0
    rejected "$PID" "$LOG" 'Barrier size must be positive'
    free_port; start_server negative "$address1" "$PORT" -1
    rejected "$PID" "$LOG" 'Barrier size must be positive'
    stop "$a"; stop "$zk1"

    start_zk zk-multi; zk2=$PID; address=$ADDRESS
    free_port; port_a=$PORT
    free_port; port_b=$PORT
    free_port; port_c=$PORT
    start_server failed-participant "$address" "$port_a" 2; failed=$PID; failed_log=$LOG
    wait_log "$failed" "$failed_log" '[BARRIER] Waiting: 1/2 servers.'
    if open_port "$port_a"; then fail 'RMI must not listen before barrier release'; fi
    free_port; start_server inconsistent "$address" "$PORT" 3
    rejected "$PID" "$LOG" 'Servers have different barrier sizes'
    stop "$failed" KILL
    java_test 35 participants "$address" 0
    pass 'killed participant disappears before barrier opens'
    start_server server-a "$address" "$port_a" 2; a=$PID; a_log=$LOG
    wait_log "$a" "$a_log" '[BARRIER] Waiting: 1/2 servers.'
    java_test 90 participants "$address" 1
    if open_port "$port_a"; then fail 'RMI must not listen before barrier release'; fi
    start_server server-b "$address" "$port_b" 2; b=$PID; b_log=$LOG
    ready "$a" "$a_log" "$port_a"; ready "$b" "$b_log" "$port_b"
    java_test 90 discovery "$address" "$port_a" "$port_b"
    pass 'fresh runtime resets barrier; two participants release it'
    start_server late-joiner "$address" "$port_c" 2; c=$PID; c_log=$LOG
    ready "$c" "$c_log" "$port_c"
    java_test 90 discovery "$address" "$port_a" "$port_b" "$port_c"
    wait_log "$c" "$c_log" '[BARRIER] Already released.'
    stop "$c"
    java_test 90 discovery "$address" "$port_a" "$port_b"
    pass 'third server bypasses released barrier'
    cli "$address"
    java_test 120 rmi "$port_a" "$port_b" "$address"
    java_test 120 locks "$address"
    java_test 120 queue "$address"
    java_test 120 orders "$port_a" "$port_b" "$address"
    java_test 120 orders "$port_a" "$port_b" "$address"
    java_test 120 competing-orders "$port_a" "$port_b"
    root=/ce_shop/locks/process-crash-test
    spawn lock-owner java -cp "$CP" IntegrationTests hold-lock "$address" "$root"; owner=$PID
    wait_log "$owner" "$LOG" 'TEST LOCK HELD'
    spawn lock-successor java -cp "$CP" IntegrationTests wait-lock "$address" "$root"; successor=$PID; successor_log=$LOG
    wait_log "$successor" "$successor_log" '[LOCK] Waiting:'
    stop "$owner" KILL
    wait_exit "$successor" 30
    if (( EXIT_CODE != 0 )) || ! grep -Fq 'PASS: successor acquired lock' "$successor_log"; then
        fail 'successor failed to acquire lock after owner process was killed'
    fi
    pass 'abrupt owner process failure, session expiration and lock handoff'
    wait_log "$a" "$a_log" '[ELECTION] Role:'
    wait_log "$b" "$b_log" '[ELECTION] Role:'

    local leader follower follower_log
    local leader_port follower_port

    if grep -Fq '[ELECTION] Role: LEADER' "$a_log"; then
        if grep -Fq '[ELECTION] Role: LEADER' "$b_log"; then
            fail 'Both servers reported leadership'
        fi

        leader=$a
        leader_port=$port_a
        follower=$b
        follower_port=$port_b
        follower_log=$b_log

    elif grep -Fq '[ELECTION] Role: LEADER' "$b_log"; then

        leader=$b
        leader_port=$port_b
        follower=$a
        follower_port=$port_a
        follower_log=$a_log

    else
        fail 'No server reported leadership'
    fi

    java_test 90 election "$address" 2 "$leader_port"

    stop "$leader" KILL

    wait_log "$follower" "$follower_log" '[ELECTION] Role: LEADER'

    java_test 90 election "$address" 1 "$follower_port"
    java_test 90 discovery "$address" "$follower_port"
    java_test 15 probe "$follower_port"

    java_test 90 pending-order "$address" "$follower_port"

    pass 'leader failure and automatic election'

    stop "$follower"
    start_server restarted "$address" "$port_a" 2; a=$PID; a_log=$LOG
    ready "$a" "$a_log" "$port_a"
    wait_log "$a" "$a_log" '[BARRIER] Already released.'
    java_test 90 persist "$port_a"
    pass 'restarted server bypasses released barrier even with no peers'
    stop "$a"; stop "$zk2"
    printf '\nALL AUTOMATED TESTS PASSED\n'
}
run
