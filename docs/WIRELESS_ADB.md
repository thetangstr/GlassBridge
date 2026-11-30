# Wireless ADB for development

Wireless debugging is optional. Normal GlassBridge operation uses Bluetooth and does not acquire a Wi-Fi lock by default. Select your glasses explicitly; these tools do not pair unknown devices or disable ADB authorization. Use a trusted local network.

## Enable a development session

Connect the glasses by a working USB data cable, join a saved Wi-Fi network, and inspect `adb devices -l`. Then:

```sh
scripts/wifi-adb.sh enable GLASSES_SERIAL
adb connect GLASSES_IP:5555
adb -s GLASSES_IP:5555 shell getprop ro.product.model
scripts/wifi-adb.sh status GLASSES_IP:5555
```

The enable command prints your device's current IP for the last three commands. Verify `RG-glasses` before installing anything. The tool only accepts the known Rokid model and requires device-side ADB authorization (`ro.adb.secure=1`). The tool restarts ADB, reconnects to the discovered Wi-Fi address, and checks that the hardware serial, model, and ADB authorization match the original device. It then starts the helper on that explicit wireless route and verifies a live matching process, rather than accepting a stale PID file. The printed model command provides a final manual check before unplugging USB.

The tool enables Wi-Fi, installs `scripts/device/wifi-adb-keepalive.sh` under `/data/local/tmp/glassbridge-adb`, and starts ADB TCP mode on port 5555. Its detached shell process checks every five seconds while its marker exists and the custom global setting `glassbridge_keep_debug_wifi` equals `1`. If firmware turns the Wi-Fi radio off, the helper requests `svc wifi enable`. It never changes accessibility settings or disables stock services.

The same custom setting opts the running glasses app into a high-performance Wi-Fi lock. The app observes changes and releases its lock when the setting becomes `0`. A lock alone cannot override the development firmware's explicit take-off Wi-Fi shutdown; the optional shell helper handles that case.

## Stop the development session

While still connected:

```sh
scripts/wifi-adb.sh stop GLASSES_IP:5555
```

This removes the helper marker, waits for its process to exit, and sets the custom app flag to `0`. It leaves normal Wi-Fi and ADB connectivity unchanged. It never kills an arbitrary PID from a stale file. To additionally return ADB to USB mode:

```sh
adb -s GLASSES_IP:5555 usb
```

If USB was used to enable a persistent ADB port, explicitly clear that optional property before returning to USB-only debugging:

```sh
adb -s GLASSES_IP:5555 shell setprop persist.adb.tcp.port -1
adb -s GLASSES_IP:5555 usb
```

## Power and reboot behavior

Keeping Wi-Fi awake consumes additional battery. Enable this helper only for development sessions, and stop it when finished. Neither the app nor the shell helper installs a boot service. The shell process ends on reboot; the custom app flag persists until `stop`, so run `stop` before rebooting if you also want the app Wi-Fi lock disabled afterward.

Some firmware accepts a persistent ADB port. Request it explicitly with `scripts/wifi-adb.sh enable GLASSES_SERIAL --persist-port`; the tool verifies the property was accepted. This preserves a port preference, not the helper process or Wi-Fi radio state. Firmware may still require USB or the glasses settings after a reboot. Android's supported wireless-debugging/pairing UI is preferable when available.

If the network changes or Wi-Fi/debugging becomes unavailable, reconnect USB and rerun the command. The optional Rokid ADB Helper or glasses settings can also restore Wi-Fi. Do not disable wear detection or stock system services to keep ADB connected.
