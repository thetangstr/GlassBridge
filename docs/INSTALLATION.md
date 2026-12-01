# Install GlassBridge 1.0.0.0

GlassBridge connects Rokid glasses to the signed-in Gemini Android app. Install the **matching phone and glasses APKs** from the same release. You do not need to compile the project or supply a Gemini API key.

The validated development pair is **Rokid RG-glasses (Android 12/API 32)** and **Pixel 9 Pro XL (Android 17/API 37)**. Other hardware, firmware, Gemini versions, and account combinations are not yet promised to work. See the [device validation report](DEVICE_VALIDATION.md).

## 1. Download the matched release

Open [GitHub Release v1.0.0.0](https://github.com/thetangstr/GlassBridge/releases/tag/v1.0.0.0), or download its assets directly:

| File | Purpose |
|---|---|
| [GlassBridge-1.0.0.0-phone.apk](https://github.com/thetangstr/GlassBridge/releases/download/v1.0.0.0/GlassBridge-1.0.0.0-phone.apk) | Install on the Android phone |
| [GlassBridge-1.0.0.0-glasses.apk](https://github.com/thetangstr/GlassBridge/releases/download/v1.0.0.0/GlassBridge-1.0.0.0-glasses.apk) | Install on the Rokid glasses |
| [SHA256SUMS](https://github.com/thetangstr/GlassBridge/releases/download/v1.0.0.0/SHA256SUMS) | File-integrity checksums |
| [SIGNING_CERTIFICATES.txt](https://github.com/thetangstr/GlassBridge/releases/download/v1.0.0.0/SIGNING_CERTIFICATES.txt) | Maintained release-signing certificate fingerprint |
| [BUILD_INFO.txt](https://github.com/thetangstr/GlassBridge/releases/download/v1.0.0.0/BUILD_INFO.txt) | Version and source-build metadata |

Both APKs report version **1.0.0.0**, Android version code **10**. Do not substitute a debug, scenario, or test-driver APK for either production APK.

## 2. Verify the downloads

Keep all five files in one directory. From that directory, check the published hashes:

```sh
# Linux
sha256sum --check SHA256SUMS
```

```sh
# macOS
shasum -a 256 -c SHA256SUMS
```

Every listed file should report `OK`. To verify APK signatures, use `apksigner` from Android SDK Build-Tools:

```sh
apksigner verify --verbose --print-certs GlassBridge-1.0.0.0-phone.apk
apksigner verify --verbose --print-certs GlassBridge-1.0.0.0-glasses.apk
```

Both must verify successfully. Their `Signer #1 certificate SHA-256 digest` values must match each other and the fingerprint in `SIGNING_CERTIFICATES.txt` from this release. A file checksum and a signing-certificate fingerprint are different checks; neither should be replaced with a fingerprint from an unrelated debug build.

## 3. Install on the correct devices

For a fresh installation, Android's APK installer can install the phone APK. Allow installation from the browser or file manager you use when Android asks.

ADB is a practical way to install the pair, especially on the glasses. Install Android SDK Platform-Tools, enable USB debugging on each device, connect a working USB **data** cable, and approve the computer's authorization prompt on the device. Debugging setup menus vary by glasses firmware.

```sh
adb devices -l
```

Identify each device by its model. In the commands below, replace `PHONE_SERIAL` and `GLASSES_SERIAL` with the actual values from your own device list. They must be different devices.

```sh
adb -s PHONE_SERIAL shell getprop ro.product.model
adb -s GLASSES_SERIAL shell getprop ro.product.model

adb -s PHONE_SERIAL install -r GlassBridge-1.0.0.0-phone.apk
adb -s GLASSES_SERIAL install -r GlassBridge-1.0.0.0-glasses.apk
```

If Android reports `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, stop and read the migration section below. Do not automatically uninstall an existing app.

## 4. Set up the phone and glasses

1. Install the official Gemini app on the phone, sign in, and complete its first-run screens. Confirm that Gemini Live works normally on the phone.
2. Pair the glasses with the phone in Bluetooth settings. Enable the glasses' **calls/microphone** and **media audio** profiles where those switches are available. A data connection alone does not prove that the glasses microphone and speakers are connected.
3. Open **GlassBridge** on the phone. Allow Nearby devices/Bluetooth and microphone access; allow notifications for the ongoing bridge controls. The companion's microphone permission supports photo requests when Gemini is minimized.
4. In Android Accessibility settings, enable **GlassBridge helper**. Leave your other accessibility services enabled. The helper operates the Gemini photo handoff and reads its captions.
5. Open **GlassBridge** on the glasses and allow camera and Nearby devices/Bluetooth access when requested. Wear the glasses for capture; Android and Rokid camera/wear policies still apply.

For minimized voice requests, the phone needs Android 13/API 33 or newer and an available English on-device speech model. If that recognizer is unavailable, do not assume that a working foreground handoff proves minimized voice requests work.

## 5. Try the flow

Wear the glasses and hold the AI temple gesture. The glasses capture a still photo, Gemini reads a short description, and the helper opens Live. Allow roughly **15–25 seconds** for a photo handoff. **Two short beeps** signal that Live is ready for your next question.

During Live, ask **“what do you see?”** or **“what about now?”** for another photo. A refresh pauses Live for the attachment/readout and then returns to the conversation. Look for **Gemini Live** at the upper-right of the lens and current response captions at the bottom.

This sends **on-demand photos**, not continuous glasses video. It does not use phone screen sharing. Looking somewhere else does not update Gemini until a new capture succeeds.

An already-trusted phone may dismiss its lock screen through Android's normal Extend Unlock behavior. When Android requires a PIN, fingerprint, or other authentication, you must authenticate. GlassBridge does not bypass that requirement.

## If the launcher works but the temple gesture does not

The physical temple gesture depends on the app's running listener. Rokid firmware (`1.27.009` and `1.29.013`) blocks Android's boot broadcast to third-party apps, and folding the glasses while the GlassBridge HUD is open can force-stop the app. To have Android restart the listener after a reboot, power loss or force-stop, enable GlassBridge's notification listener once after installing the glasses app:

```sh
adb -s GLASSES_SERIAL shell cmd notification allow_listener com.kailor.rokidgemini.glasses/com.kailor.rokidgemini.glasses.BootStartListener
```

The listener reads no notifications; Android binding it is only how GlassBridge gets started. Without it, open GlassBridge from the glasses launcher once after each reboot.

GlassBridge closes its HUD and ends the session when it receives the Rokid wear sensor's take-off event. Take the glasses off with the arms open and allow the display to return to the launcher before folding. An immediate fold or power loss can occur before the app receives that event.

The complete fresh-install and denied-permission combinations have **not** been validated. In particular, background-launch behavior can depend on glasses firmware and an existing permission grant.

If opening GlassBridge from the glasses launcher works but the temple gesture does not bring its HUD forward, inspect **Display over other apps** in the glasses' Android app settings and the firmware's background-launch policy. Enable that permission only for GlassBridge if you accept it. This guide does not apply a blanket app-op grant.

For a read-only ADB check:

```sh
adb -s GLASSES_SERIAL shell appops get com.kailor.rokidgemini.glasses SYSTEM_ALERT_WINDOW
```

Include the permission state and exact firmware/app versions in a bug report; redact device identifiers and account details.

## Migrating from a local debug installation

The official release uses a maintained production signing certificate. An earlier local/development APK is signed differently, so Android will reject an in-place update even when its package name matches.

**Migration is a separate, explicit choice. Uninstalling deletes that app's local settings and data.** Before choosing it, record your GlassBridge preferences and preserve any local data you need. There is no automatic preference transfer between differently signed installations.

Only after you choose to reset those local installations, uninstall the old pair yourself:

```sh
adb -s PHONE_SERIAL uninstall com.kailor.rokidgemini.phone
adb -s GLASSES_SERIAL uninstall com.kailor.rokidgemini.glasses
```

Then install the release pair using step 3 and repeat permission/helper setup. These commands are not part of the normal fresh-install or update path, and the project does not run them automatically.

Future official releases signed with the **same maintained certificate** can normally update using `adb install -r` without uninstalling. Always verify the matched pair and release metadata first.

## Optional wireless debugging

After installation, normal operation uses Bluetooth; ADB is not needed to use the bridge. For development over Wi-Fi, use the separate [wireless ADB guide](WIRELESS_ADB.md). Its optional debug keeper has power/reboot limits and is not part of normal GlassBridge operation.
