#!/usr/bin/env bash
# Runs the real program against virtual headphones, on private message buses. Touches no real Bluetooth.
# Needs dbus-daemon, python-dbus and python-gobject; without them the test is skipped.
# Usage: virtual.sh PEATS_FAST [WINDOW_TEST]
set -u
app=$1 window=${2:-}
python=${PYTHON:-python3}
here=$(cd "$(dirname "$0")" && pwd)
command -v dbus-daemon >/dev/null && $python -c 'import dbus, gi' 2>/dev/null || { echo "skipped: needs dbus-daemon, python-dbus and python-gobject"; exit 77; }

# Each scenario has a home, a bus and headphones of its own, so they can run side by side.
start() { # start [away|refuse|stubborn]
    failed=0
    tmp=$(mktemp -d)
    trap 'kill $(jobs -p) 2>/dev/null; wait 2>/dev/null; rm -rf "$tmp"' EXIT
    export HOME=$tmp XDG_CONFIG_HOME=$tmp/config XDG_CACHE_HOME=$tmp/cache XDG_RUNTIME_DIR=$tmp/run QT_QPA_PLATFORM=offscreen
    mkdir -m 700 "$tmp/run"
    export DBUS_SYSTEM_BUS_ADDRESS=unix:path=$tmp/bus DBUS_SESSION_BUS_ADDRESS=unix:path=$tmp/bus
    dbus-daemon --session --nofork --nopidfile --address="$DBUS_SYSTEM_BUS_ADDRESS" 2>"$tmp/bus.log" &
    for _ in $(seq 50); do [ -S "$tmp/bus" ] && break; sleep 0.1; done
    : >"$tmp/log"
    FAKE=${1:-} $python "$here/fake_bluez.py" "$tmp/log" &
    for _ in $(seq 100); do grep -q ready "$tmp/log" && return; sleep 0.1; done
    echo "FAILED  the virtual headphones did not start"; exit 1
}
check() { # check WHAT COMMAND...
    local what=$1; shift
    if "$@"; then echo "ok      $what"; else echo "FAILED  $what"; failed=1; fi
}
expect() { # expect CODE TEXT ARGS...: runs a command, checks its exit code and that its output contains TEXT.
    local code=$1 text=$2 out got; shift 2
    out=$(timeout 30 "$app" "$@" 2>&1); got=$?
    if [ "$got" = "$code" ] && [[ $out == *"$text"* ]]; then echo "ok      $*"
    else echo "FAILED  $*: exit $got, expected $code with \"$text\". It said: $out"; failed=1; fi
}
logged() { check "received $2 x$1" [ "$(grep -c "$2" "$tmp/log")" = "$1" ]; }

commands() {
    start
    expect 2 "Unknown command" nonsense
    expect 0 "battery: 85%" status
    expect 0 "anc: transparency" anc cycle
    logged 1 "000a031102"
    expect 0 "game: on" game toggle
    expect 0 "eq: Bass boost" eq bass boost
    logged 10 "001d0e02"
    exit $failed
}

tray() { # With the program running in the tray, commands go through it, and so does the icon.
    start
    "$app" --tray & local pid=$!
    for _ in $(seq 100); do grep -q ^tray "$tmp/log" && break; sleep 0.1; done
    local item; item=$(sed -n 's/^tray //p' "$tmp/log" | head -1)
    icon() { dbus-send --print-reply --dest="$item" /StatusNotifierItem org.freedesktop.DBus.Properties.Get string:org.kde.StatusNotifierItem string:IconName | grep -o '"[^"]*"'; }
    expect 0 "anc: off" anc off
    check "tray icon shows off" [ "$(icon)" = '"dev.peatsfast-off-symbolic"' ]
    dbus-send --print-reply --dest="$item" /StatusNotifierItem org.kde.StatusNotifierItem.SecondaryActivate int32:0 int32:0 >/dev/null
    sleep 1.5
    check "a middle click switches noise cancelling on" [ "$(icon)" = '"dev.peatsfast-anc-symbolic"' ]
    expect 0 "anc: on" status
    dbus-send --print-reply --dest="$item" /StatusNotifierItem org.kde.StatusNotifierItem.Activate int32:0 int32:0 >/dev/null
    sleep 2
    check "still running after its window opens" kill -0 $pid
    exit $failed
}

window() { start; "$window" || failed=1; exit $failed; }
stubborn() { start stubborn; expect 1 "game: off" game on; exit $failed; }
away() { start away; expect 1 "aren't connected to this computer" anc on; logged 0 "000a03"; exit $failed; }
refuse() { start refuse; expect 1 "didn't answer" status; exit $failed; }

out=$(mktemp -d)
names=(commands tray stubborn away refuse)
[ -n "$window" ] && names+=(window)
pids=()
for n in "${names[@]}"; do ("$n") >"$out/$n" 2>&1 & pids+=($!); done
result=0
for i in "${!names[@]}"; do
    wait "${pids[$i]}" || result=1
    echo "== ${names[$i]}"; cat "$out/${names[$i]}"
done
rm -rf "$out"
exit $result
