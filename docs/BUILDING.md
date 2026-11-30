# Building and signing

## Toolchain

The reproducible Gradle path is pinned to:

- JDK 17
- Gradle 8.9, with a verified wrapper and distribution SHA-256
- Android Gradle Plugin 8.7.3
- Android SDK Platform 34 / Build-Tools 34.0.0 for the SDK-only path
- Java 11 bytecode and minimum Android API 31

Google documents Gradle 8.9 and JDK 17 for the AGP 8.7 line in its [release notes](https://developer.android.com/build/releases/agp-8-7-0-release-notes). The wrapper checksum is listed in [Gradle's official checksum reference](https://gradle.org/release-checksums/).

Do not silently update these versions during a functional fix. Update the toolchain separately and run both build and device checks.

## Gradle variants

```sh
./gradlew :phone-app:assembleProductionDebug :glasses-app:assembleDebug
./gradlew :phone-app:assembleProductionRelease :glasses-app:assembleRelease
./gradlew :phone-app:lintProductionDebug :glasses-app:lintDebug
```

Release APKs are not automatically signed. Debug signing is for local development. Gradle and the SDK-only builder share the ignored project-local `debug.keystore`, creating it locally when needed. Keep release credentials outside the repository and inject them through the release environment after review.

The phone `scenario` flavor adds a same-signature test bridge from `tests/target-support` and an overlay manifest. Normal `production` variants exclude that source and manifest. The independent scenario driver lives under `tests/android`. Read the testing documentation before installing a scenario build on a real phone.

Gradle build products use `.gradle-build/<module>/`, while the optional SDK-only build uses each module's `build/` and `dist/`. This prevents one build path from deleting the other's intermediate files.

The source manifests retain `package` for the SDK-only build. AGP uses `namespace`/`applicationId`; `gradle/manifest-source.gradle` generates its manifest input without that deprecated source attribute. The generated input is not committed.

## Fast SDK-only path

```sh
export ANDROID_HOME=/path/to/Android/sdk
./build.sh
```

The script needs `aapt2`, `d8`, `zipalign`, `apksigner`, a JDK 17 compiler and `zip`. On macOS it can find a local JDK with `java_home`; on other systems set `JAVA_HOME` yourself. It creates an ignored local debug keystore with the standard development password `android`. That key is not a release secret and must not be published or used for releases.

## Install carefully

List devices, then select each one explicitly:

```sh
adb devices -l
adb -s GLASSES_SERIAL install -r path/to/glasses-debug.apk
adb -s PHONE_SERIAL install -r path/to/phone-debug.apk
```

Changing signing keys cannot update an already-installed package in place. Do not automatically uninstall a user's app to work around this: uninstalling deletes app data and permissions. Reuse a local development key or explain the required migration.

## Release gate

A public release needs a clean build, host checks, scenario checks, physical microphone/speaker checks, a reviewed device/version matrix, a source-license decision, attribution audit, and a scan for private data. CI can establish compile/test results; it cannot certify a physical glasses/Gemini/account interaction.

## Package a signed production release

Build the ordinary production releases from the reviewed source commit:

```sh
./gradlew --no-daemon :shared:check \
  :phone-app:assembleProductionRelease :glasses-app:assembleRelease \
  :phone-app:lintProductionRelease :glasses-app:lintRelease
```

Maintain the release keystore and password files outside Git. The local
`.release-signing/` directory is ignored and forbidden by the publication guard;
it is an optional local storage location, not a backup strategy. Keep secure
backups of the signing identity so future releases can update installed apps.
Do not use the development/debug key for official releases.

Set these environment variables to **paths and an alias**, never password values:

```sh
export GLASSBRIDGE_KEYSTORE=/absolute/private/location/release.jks
export GLASSBRIDGE_KEY_ALIAS=glassbridge-release
export GLASSBRIDGE_STORE_PASS_FILE=/absolute/private/location/store-password
export GLASSBRIDGE_KEY_PASS_FILE=/absolute/private/location/key-password
python3 scripts/package-release.py
```

Password files contain the password on their first line and must have owner-only
permissions (`chmod 600`). `GLASSBRIDGE_KEY_PASS_FILE` is optional and defaults to
the store password file. When both paths identify the same file, the tool omits
`--key-pass` so `apksigner` uses its documented store-password fallback; it does
not attempt to read a second password line. Use a distinct owner-only file if the
private key has a different password. The tool supplies password file references; password
contents never appear in its command arguments or output. Never enable shell
tracing around credential creation or place passwords in workflow inputs.

The packager reads `VERSION` and the two unsigned Gradle release APKs. It checks
package IDs, matching Android version codes, version names, absence of scenario
controls, and disabled `debuggable`/`testOnly` flags before signing. It aligns both
APKs, signs them with the maintained identity, verifies alignment and signatures,
and requires matching signer certificates. It creates a new
`dist/release/<version>/` directory containing:

- `GlassBridge-<version>-phone.apk` and `GlassBridge-<version>-glasses.apk`
- `SHA256SUMS` and `SIGNING_CERTIFICATES.txt`
- `BUILD_INFO.txt`, recording the source commit and unsigned input hashes

Existing output directories are refused. `--phone`, `--glasses`, and `--output`
can select reviewed input/output paths explicitly. `GLASSBRIDGE_BUILD_TOOLS`
can override the default `$ANDROID_HOME/build-tools/34.0.0` directory. The tool
does not generate keys, build source, install APKs, or publish a GitHub Release.
Verify the source commit and use the resulting exact pair for device acceptance
before uploading release assets. See [the release gate](RELEASING.md).

## Manual release-candidate workflow

The **Prepare unsigned release candidates** GitHub Actions workflow runs only
through `workflow_dispatch`. It builds production releases, runs host checks and
lint, checks the test boundary, and uploads clearly named unsigned candidates
with input hashes and source commit metadata. It has a read-only repository token,
no signing credentials, and no publishing step. These artifacts are for maintainer
review; they are not end-user downloads. A manual workflow file does not imply
that a remote run, signing environment, or GitHub Release is configured.
