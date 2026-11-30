#!/usr/bin/env bash
# Explicit, optional development tooling. Never used by normal app startup.
set -euo pipefail
GB_ADB="${GLASSBRIDGE_ADB:-adb}"
GB_REMOTE_DIR=/data/local/tmp/glassbridge-adb
GB_DEBUG_SETTING=glassbridge_keep_debug_wifi
GB_SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
usage() {
  cat <<'HELP'
Usage:
  scripts/wifi-adb.sh enable DEVICE_SERIAL [--persist-port]
  scripts/wifi-adb.sh status DEVICE_SERIAL_OR_IP:PORT
  scripts/wifi-adb.sh stop DEVICE_SERIAL_OR_IP:PORT

Select the Rokid glasses explicitly. Enable normally starts over USB on a saved
Wi-Fi network. It installs a detached, marker-controlled shell helper that can
reenable Wi-Fi after Rokid's take-off timer. Stop ends that helper and releases
the optional app Wi-Fi lock; it does not disable the normal Wi-Fi radio or ADB.
--persist-port explicitly requests persist.adb.tcp.port=5555 when supported.
HELP
}
if [[ $# -lt 2 ]]; then usage >&2; exit 2; fi
GB_ACTION="$1"
GB_SERIAL="$2"
shift 2
GB_PERSIST=0
if [[ $# -gt 0 ]]; then
  if [[ "$GB_ACTION" == enable && $# == 1 && "$1" == --persist-port ]]; then GB_PERSIST=1
  else usage >&2; exit 2; fi
fi
case "$GB_ACTION" in enable|stop|status) ;; *) usage >&2; exit 2 ;; esac
adb_shell() { "$GB_ADB" -s "$GB_SERIAL" shell "$@"; }
if [[ "$("$GB_ADB" -s "$GB_SERIAL" get-state 2>/dev/null | tr -d '\r')" != device ]]; then
  echo "Selected device is not online. Reconnect USB or enable its Wi-Fi/debugging first." >&2
  exit 1
fi
GB_MODEL="$(adb_shell getprop ro.product.model | tr -d '\r')"
case "$GB_MODEL" in RG-glasses|RG_glasses) ;; *) echo "Refusing unexpected model: $GB_MODEL" >&2; exit 1 ;; esac

stop_keeper() {
  # Only remove our marker. Never kill a PID read from a potentially stale file.
  adb_shell sh -s <<'DEVICE'
GB_DIR=/data/local/tmp/glassbridge-adb
rm -f "$GB_DIR/enabled"
GB_PID="$(cat "$GB_DIR/pid" 2>/dev/null)"
case "$GB_PID" in
  ''|*[!0-9]*) exit 0 ;;
esac
GB_COMMAND="$(tr '\000' ' ' 2>/dev/null < "/proc/$GB_PID/cmdline")"
case "$GB_COMMAND" in
  *glassbridge-adb/keepalive.sh*|*glassbridge-wifi-adb-keepalive.sh*) ;;
  *) rm -f "$GB_DIR/pid"; exit 0 ;;
esac
GB_TRIES=0
while kill -0 "$GB_PID" 2>/dev/null && [ "$GB_TRIES" -lt 7 ]; do
  sleep 1
  GB_TRIES=$((GB_TRIES + 1))
done
if kill -0 "$GB_PID" 2>/dev/null; then
  echo "Old keeper has not exited; inspect it before enabling another instance." >&2
  exit 1
fi
DEVICE
}

case "$GB_ACTION" in
  enable)
    if [[ "$(adb_shell getprop ro.adb.secure | tr -d '\r')" != 1 ]]; then
      echo "Refusing Wi-Fi ADB without device-side ADB authorization. Use USB." >&2
      exit 1
    fi
    if [[ "$GB_PERSIST" == 1 ]]; then
      adb_shell setprop persist.adb.tcp.port 5555
      if [[ "$(adb_shell getprop persist.adb.tcp.port | tr -d '\r')" != 5555 ]]; then
        echo "Firmware did not accept the persistent port; retry without --persist-port." >&2
        exit 1
      fi
    fi
    adb_shell svc wifi enable
    GB_IP=""
    for GB_TRY in {1..20}; do
      GB_IP="$(adb_shell ip -4 addr show wlan0 | awk '/inet / { sub(/\/.*/, "", $2); print $2; exit }' | tr -d '\r')"
      if [[ "$GB_IP" =~ ^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$ ]]; then break; fi
      sleep 1
    done
    if [[ ! "$GB_IP" =~ ^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
      echo "No Wi-Fi address. Join a saved network in glasses settings, then retry." >&2
      exit 1
    fi
    GB_DEVICE_ID="$(adb_shell getprop ro.serialno | tr -d '\r')"
    if [[ -z "$GB_DEVICE_ID" ]]; then
      echo 'Cannot verify device identity after ADB restart: missing serial property.' >&2
      exit 1
    fi
    stop_keeper
    adb_shell mkdir -p "$GB_REMOTE_DIR"
    "$GB_ADB" -s "$GB_SERIAL" push "$GB_SCRIPT_DIR/device/wifi-adb-keepalive.sh" "$GB_REMOTE_DIR/keepalive.sh"
    adb_shell chmod 755 "$GB_REMOTE_DIR/keepalive.sh"
    # Restart adbd before launching the shell helper: adbd teardown can kill it.
    "$GB_ADB" -s "$GB_SERIAL" tcpip 5555
    GB_SERIAL="$GB_IP:5555"
    GB_CONNECTED=0
    for GB_TRY in {1..20}; do
      "$GB_ADB" connect "$GB_SERIAL" >/dev/null 2>&1 || true
      if [[ "$("$GB_ADB" -s "$GB_SERIAL" get-state 2>/dev/null | tr -d '\r')" == device ]]; then
        GB_CONNECTED=1
        break
      fi
      sleep 1
    done
    if [[ "$GB_CONNECTED" != 1 ]]; then
      echo 'ADB restarted but wireless reconnection failed. Reconnect USB and retry.' >&2
      exit 1
    fi
    if [[ "$(adb_shell getprop ro.serialno | tr -d '\r')" != "$GB_DEVICE_ID" ||
          "$(adb_shell getprop ro.product.model | tr -d '\r')" != "$GB_MODEL" ||
          "$(adb_shell getprop ro.adb.secure | tr -d '\r')" != 1 ]]; then
      echo 'Wireless device identity or ADB authorization differs; helper was not started.' >&2
      exit 1
    fi
    adb_shell settings put global "$GB_DEBUG_SETTING" 1
    adb_shell touch "$GB_REMOTE_DIR/enabled"
    adb_shell sh -s <<'DEVICE'
GB_DIR=/data/local/tmp/glassbridge-adb
nohup /system/bin/sh "$GB_DIR/keepalive.sh" > "$GB_DIR/keeper.log" 2>&1 < /dev/null &
GB_TRIES=0
while [ "$GB_TRIES" -lt 5 ]; do
  GB_PID="$(cat "$GB_DIR/pid" 2>/dev/null)"
  case "$GB_PID" in
    ''|*[!0-9]*) ;;
    *)
      GB_COMMAND="$(tr '\000' ' ' 2>/dev/null < "/proc/$GB_PID/cmdline")"
      case "$GB_COMMAND" in
        *glassbridge-adb/keepalive.sh*)
          if kill -0 "$GB_PID" 2>/dev/null; then
            echo "GlassBridge keeper verified: $GB_PID"
            exit 0
          fi
          ;;
      esac
      ;;
  esac
  sleep 1
  GB_TRIES=$((GB_TRIES + 1))
done
echo 'Keeper process was not verified; inspect keeper.log.' >&2
exit 1
DEVICE
    printf 'Configured optional Wi-Fi ADB debugging. Verify with:\n  adb connect %s:5555\n  adb -s %s:5555 shell getprop ro.product.model\n' "$GB_IP" "$GB_IP"
    echo 'Keepalive ends on stop or reboot. This is not a reboot-persistent daemon.'
    ;;
  stop)
    GB_STOP_RESULT=0
    stop_keeper || GB_STOP_RESULT=$?
    adb_shell settings put global "$GB_DEBUG_SETTING" 0
    if [[ "$GB_STOP_RESULT" != 0 ]]; then
      echo 'App Wi-Fi lock disabled and keeper marker removed; process exit was not confirmed.' >&2
      exit "$GB_STOP_RESULT"
    fi
    echo 'Debug Wi-Fi keeper stopped; app Wi-Fi lock disabled. Radio and ADB left unchanged.'
    ;;
  status)
    printf 'Model: %s\nDebug Wi-Fi flag: ' "$GB_MODEL"
    adb_shell settings get global "$GB_DEBUG_SETTING"
    printf 'ADB TCP port: '
    adb_shell getprop service.adb.tcp.port
    printf 'Persistent ADB port (firmware-dependent): '
    adb_shell getprop persist.adb.tcp.port
    adb_shell sh -s <<'DEVICE'
GB_DIR=/data/local/tmp/glassbridge-adb
if [ -f "$GB_DIR/enabled" ]; then echo 'Keeper marker: enabled'; else echo 'Keeper marker: absent'; fi
GB_PID="$(cat "$GB_DIR/pid" 2>/dev/null)"
case "$GB_PID" in
  ''|*[!0-9]*) echo 'Keeper process: not recorded' ;;
  *)
    GB_COMMAND="$(tr '\000' ' ' 2>/dev/null < "/proc/$GB_PID/cmdline")"
    case "$GB_COMMAND" in
      *glassbridge-adb/keepalive.sh*|*glassbridge-wifi-adb-keepalive.sh*)
        if kill -0 "$GB_PID" 2>/dev/null; then echo 'Keeper process: running'; else echo 'Keeper process: stopped'; fi ;;
      *) echo 'Keeper process: stale PID record' ;;
    esac
    ;;
esac
DEVICE
    ;;
esac
