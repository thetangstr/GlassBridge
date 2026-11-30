#!/system/bin/sh
# Optional development-session helper, launched as shell by scripts/wifi-adb.sh.
# No app can enable Wi-Fi on our behalf on current Android; the app's Wi-Fi lock
# alone also cannot override Rokid's explicit take-off radio shutdown.
GB_ADB_DIR="${GLASSBRIDGE_ADB_DIR:-/data/local/tmp/glassbridge-adb}"
GB_CHECK_SECONDS="${GLASSBRIDGE_WIFI_CHECK_SECONDS:-5}"
GB_DEBUG_SETTING=glassbridge_keep_debug_wifi
GB_LOCK_DIR="$GB_ADB_DIR/keeper.lock"
mkdir -p "$GB_ADB_DIR" || exit 1

if ! mkdir "$GB_LOCK_DIR" 2>/dev/null; then
    # Allow a concurrent owner a moment to publish its PID after mkdir.
    if [ ! -s "$GB_LOCK_DIR/pid" ]; then sleep 1; fi
    GB_OLD_PID="$(cat "$GB_LOCK_DIR/pid" 2>/dev/null)"
    case "$GB_OLD_PID" in
        ''|*[!0-9]*) ;;
        *)
            GB_OLD_COMMAND="$(tr '\000' ' ' 2>/dev/null < "/proc/$GB_OLD_PID/cmdline")"
            case "$GB_OLD_COMMAND" in
                *glassbridge-adb/keepalive.sh*|*glassbridge-wifi-adb-keepalive.sh*)
                    if kill -0 "$GB_OLD_PID" 2>/dev/null; then exit 0; fi
                    ;;
            esac
            ;;
    esac
    rm -f "$GB_LOCK_DIR/pid"
    rmdir "$GB_LOCK_DIR" 2>/dev/null || exit 1
    mkdir "$GB_LOCK_DIR" 2>/dev/null || exit 1
fi
printf '%s\n' "$$" > "$GB_LOCK_DIR/pid"
printf '%s\n' "$$" > "$GB_ADB_DIR/pid"
cleanup() {
    if [ "$(cat "$GB_ADB_DIR/pid" 2>/dev/null)" = "$$" ]; then rm -f "$GB_ADB_DIR/pid"; fi
    if [ "$(cat "$GB_LOCK_DIR/pid" 2>/dev/null)" = "$$" ]; then
        rm -f "$GB_LOCK_DIR/pid"
        rmdir "$GB_LOCK_DIR" 2>/dev/null || true
    fi
}
trap cleanup EXIT
trap 'exit 0' INT TERM

while [ -f "$GB_ADB_DIR/enabled" ] && [ "$(settings get global "$GB_DEBUG_SETTING")" = "1" ]; do
    if [ "$(settings get global wifi_on)" != "1" ]; then
        if svc wifi enable; then
            echo "GlassBridge debug helper requested Wi-Fi enable"
        else
            echo "GlassBridge debug helper could not enable Wi-Fi" >&2
        fi
    fi
    sleep "$GB_CHECK_SECONDS"
done
