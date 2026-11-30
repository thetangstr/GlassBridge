# Third-party notices and acknowledgments

GlassBridge is independent of Google and Rokid. Product names identify the systems the project interoperates with; they do not imply endorsement, affiliation, or permission to use a trademark as an official product identity.

## Code distributed in this repository

| Component | Source | License / notice |
|---|---|---|
| Gradle 8.9 wrapper scripts and wrapper JAR | [Gradle upstream, tag v8.9.0](https://github.com/gradle/gradle/tree/v8.9.0) | Apache License 2.0; original script headers retained and [license copy included](licenses/Gradle-APACHE-2.0.txt) |
| GlassBridge Java, manifests, build configuration and documentation | This project and its contributors | [MIT](LICENSE), except where another notice applies; see the provenance qualification below |

The wrapper JAR SHA-256 is `498495120a03b9a6ab5d155f5de3c8f0d986a449153702fb80fc80e134484f17`, verified against [Gradle's published checksum reference](https://gradle.org/release-checksums/).

No third-party runtime library artifact was identified in the reviewed application imports/build inputs. The app sources use Android/JDK APIs and the project's shared protocol. This is a dependency inventory, not proof of authorship of every pre-existing line.

## Tools, platforms and external apps

These are acknowledged dependencies or interoperability targets, not code that GlassBridge bundles into its application source:

- **Android / Android Open Source Project**: framework APIs, Bluetooth, Camera2, accessibility, audio, content sharing and keyguard behavior. [Android source](https://source.android.com/) and [developer documentation](https://developer.android.com/).
- **Android SDK and Android Gradle Plugin**: compilation, packaging, signing and lint tooling. They retain their own licenses and terms; the Android SDK is not relicensed under this project's MIT license.
- **Google Gemini and Google app**: external apps that perform model conversations and expose the UI used by the helper. Their code, models, branding and service terms are not part of GlassBridge's license.
- **Android on-device speech recognition**: device-provided recognition service used for local command detection; no speech model or Google service implementation is bundled here.
- **Rokid / YodaOS**: target glasses platform, hardware gestures, camera and Bluetooth behavior. The stock firmware and companion apps are not bundled or relicensed.
- **OpenJDK and Gradle**: development toolchain. CI additionally uses actions maintained by GitHub, Gradle, and the Android setup action maintainers, under their own licenses.

## Pre-existing prototype provenance

The initial prototype arrived without a version history or upstream attribution file. Inspection did not identify an incorporated third-party repository or license header in its custom Java sources. That does **not** establish that all earlier code was independently authored. The maintainer authorized publishing this project under MIT. Preserve any upstream attribution that is identified; an authorization is not an independent authorship audit. Please report missing attribution with a precise source link and affected files.

## Test audio

Do not commit personal recordings or locally generated Apple system-voice audio fixtures. The repository ignores PCM/audio outputs. Tests should generate fixtures locally under the terms of the selected speech engine or use fixtures whose redistribution permission is explicitly documented. Availability of a voice on a development machine is not evidence that its output may be republished.
