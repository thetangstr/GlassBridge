# ChatGPT Assistant Target Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** When ChatGPT is the phone's default assistant, the temple gesture runs a ChatGPT voice conversation that sees the glasses photo and adds fresh photos on request, with the Pixel pocketed and locked. Gemini users see no change.

**Architecture:** A pure `AssistantTarget` resolver in `shared/` maps the phone's `Settings.Secure "assistant"` component to GEMINI, CHATGPT or UNSUPPORTED at each `start_session`. `SnapshotHandoffActivity` branches on it. The Gemini branch keeps today's code. The ChatGPT branch launches ChatGPT, and a `ChatGptVoiceDriver`, owned by the existing accessibility service, starts voice, sends the photo with a short line, and reads captions. A new notification listener watches ChatGPT's `voice_mode_ongoing` notification. It confirms voice is running while the phone is locked and presses **Hang Up** to end the session.

**Tech Stack:** Java 11 Android apps (minSdk 31, targetSdk 34), plain-Java checks in `shared/` run by Gradle `JavaExec` tasks, ADB on-device verification.

**Spec:** `docs/superpowers/specs/2026-12-01-chatgpt-assistant-target-design.md`

## Revision 2026-12-01: Muse first (overrides names below)

The maintainer redirected to Meta Muse (see the spec's "Revision" section). Task 1 is done. The tasks below run with these substitutions.

**Names that change:**

| Plan says | Build instead |
|---|---|
| `CHATGPT`, `"ChatGPT"`, `com.openai.chatgpt` | `MUSE`, label `"Muse"`, `com.facebook.aura` |
| `ChatGptFlow` (+ checks) | `AssistantCallFlow` (+ `AssistantCallFlowChecks`) |
| `ChatGptVoiceNotificationListener` | `AssistantCallNotificationListener` |
| `ChatGptVoiceDriver` | `MuseCallDriver` |
| voice notification `voice_mode_ongoing` / `ChatGPT Voice` | `aura_voice_call_v2` (any title) |
| `Start a voice conversation` | `Start voice call` |
| share target `com.openai.chatgpt/.MainActivity` | `com.facebook.aura/.share.AuraShareIntentHandlerActivity` |

`AssistantCallFlow` states are `OPENING`, `STARTING_CALL`, `CALL_RUNNING`, `ATTACHING`, `SENT`, `LIVE`, `ENDED`, `FAILED`. Its actions are `TAP_START_CALL`, `ATTACH_AND_SEND_PHOTO`, `SIGNAL_READY`, `REPORT_ERROR`, `HANG_UP` and `NONE`. Its parameter `voiceNotificationPresent` is renamed `callNotificationPresent`.

**What else changes:**

- **AssistantTarget:** `com.facebook.aura` maps to `MUSE`. `com.openai.chatgpt` maps to `UNSUPPORTED` until the ChatGPT follow-up. The unsupported message becomes `Set Gemini or Muse as the phone's default assistant`. In Task 2's checks, replace the ChatGPT case with Muse (`com.facebook.aura/.assist.HatchVoiceInteractionService` → MUSE) and add `com.openai.chatgpt/...` → UNSUPPORTED.
- **Photo attach** (first and refresh) is the share intent during the live call, then a tap on send. Both are proven on device. No text line is needed: in the test, Muse answered the spoken question about the newest photo. Ruling: drop "Here's what I'm looking at now" for Muse unless the device test shows stale answers.
- **First-run sheets:** before tapping `Start voice call`, the driver dismisses any sheet with desc `Dismiss` or `Close sheet`, and taps "Talk to Muse" if the voice intro appears.
- **Device setup:** the Pixel 4's glasses audio connects via Settings → Bluetooth → Glasses_0422 → Connect (check the button text first, because it turns into Disconnect). For tests the Pixel 9's Bluetooth is off.

## Global Constraints

- ChatGPT package: `com.openai.chatgpt`. Gemini packages: `com.google.android.googlequicksearchbox`, `com.google.android.apps.bard`.
- ChatGPT UI selectors (content-description, verified 2026-12-01, ChatGPT 1.2026.314): `Start a voice conversation`, `Attachment`, `Ask ChatGPT` (composer), `End` (end voice).
- ChatGPT voice notification: channel `voice_mode_ongoing`, title `ChatGPT Voice`, actions `Mute` and `Hang Up`.
- Line sent with every photo: `Here's what I'm looking at now.`
- Unsupported HUD message: `Set Gemini or ChatGPT as the phone's default assistant`.
- Unreadable or empty default assistant → `GEMINI` (Gemini users must see no change).
- Accessibility automation is limited to the selected assistant's packages. Do not automate the system photo picker or write to MediaStore without the maintainer's OK.
- No phone-wide audio route changes in v1. The ready beeps (HUD status `LIVE`) are sent only after ChatGPT voice is confirmed running **and** the photo is confirmed sent.
- The Gemini path's code and behavior stay unchanged. The Pixel 9 Gemini regression must pass.
- Commits go to branch `feat/chatgpt-assistant-target` only. No push, merge or deploy without the maintainer's go.
- **Device test setup.** The glasses connect to whichever bonded phone runs the GlassBridge SPP server, preferring the last one used (`PhoneTransportClient`, `last_bt_mac`). For ChatGPT tests:
  1. Install the phone APK on the Pixel 4 XL (`99201FFBA003A8`, already bonded to `Glasses_0422`), complete the helper setup, and turn on its Bluetooth.
  2. Use **Pause bridge** in the Pixel 9's GlassBridge so the glasses fall through to the Pixel 4.
  3. Reverse both steps for the Gemini regression.

  The glasses run the side-by-side `com.kailor.glassbridge.foldtest` build.

## Review Focus

1. **Stale photo after a new session starts.** A driver callback from session N must not send a photo into session N+1's chat. This is covered by `ChatGptFlowChecks.staleSessionIgnored` (Task 3).
2. **Bluetooth link drops mid-conversation.** ChatGPT must hang up and release the mic, the same as on `stop_session`. This is covered by Task 6's link-loss step and on-device check.
3. **ChatGPT voice never starts (UI changed or not signed in).** The HUD must show an error within a bounded time, never `LIVE`. This is covered by `ChatGptFlowChecks.timeoutBeforeVoiceFails` (Task 3).
4. **Default assistant changes between sessions.** It's re-read at every `start_session` and never cached. This is covered by Task 2's on-device step that switches Monica → ChatGPT → Google between taps.
5. **Photo hand-off upload fails** ("An error has occurred" in ChatGPT). The driver reports `ERROR` and does not signal ready. This is covered by Task 1 (go/no-go) and `ChatGptFlowChecks.photoNotConfirmedNoReady` (Task 3).

---

### Task 1: Go/no-go probe for the photo hand-off and default-assistant readability (throwaway)

**Files:**
- Create (scratch, not committed): `.storage/scratch/chatgpt-probe/` containing a minimal APK `com.kailor.glassbridge.probe` (targetSdk 34) with a private `FileProvider`-style provider (copy `phone-app/src/.../SnapshotProvider.java` and rename its authority to `com.kailor.glassbridge.probe.snapshot`) and one exported activity.

- [ ] **Step 1:** The probe activity logs `Settings.Secure.getString(getContentResolver(), "assistant")` with tag `GBProbe`, catching `SecurityException` and logging `BLOCKED`.
- [ ] **Step 2:** The probe shares a bundled JPEG of `ZEBRA 47` to `com.openai.chatgpt/.MainActivity`. It uses `ACTION_SEND`, type `image/jpeg`, `EXTRA_STREAM`, `ClipData`, and `FLAG_GRANT_READ_URI_PERMISSION`, the same as `SnapshotHandoffActivity.sendSnapshot()`.
- [ ] **Step 3:** Build with `.storage/scratch/android-sdk` build-tools 34. Install on the Pixel 4 XL (`99201FFBA003A8`) and the Pixel 9 Pro XL (wireless ADB). Run it, and capture `adb logcat -s GBProbe` and a screenshot.
  - Pass: the Pixel 4 logs `com.openai.chatgpt/...AssistantVoiceInteractionService`, the Pixel 9 logs a Google component, and ChatGPT shows the photo attached **without** "An error has occurred".
- [ ] **Step 4: Decide.**
  - Both pass: continue.
  - The share fails: stop and ask the maintainer about the MediaStore and photo-picker fallback.
  - Reading the setting is `BLOCKED`: Task 2 adds the setup picker (see Task 2, Step 6).
  - Uninstall the probe from both phones. Record the results in the PR description later.

### Task 2: AssistantTarget resolver and session-start detection

**Files:**
- Create: `shared/com/kailor/rokidgemini/proto/AssistantTarget.java`
- Create: `tests/unit/com/kailor/rokidgemini/proto/AssistantTargetChecks.java`
- Modify: `shared/build.gradle` (register `assistantTargetChecks` like `readinessChecks` and hook it into `check`)
- Modify: `phone-app/src/com/kailor/rokidgemini/phone/GeminiBridgeService.java` (`handleControl` `start_session` branch, `sendHudJson`, `modeStatus`)
- Modify: `phone-app/src/com/kailor/rokidgemini/phone/MainActivity.java` (show detected target)

**Interfaces:**
- Produces:
  - `public enum AssistantTarget { GEMINI, CHATGPT, UNSUPPORTED; public String hudLabel(); }`, with labels `"Gemini Live"`, `"ChatGPT"` and `"Assistant"`.
  - `public static final class AssistantTarget.Resolution { public final AssistantTarget target; public final String reason; }`
  - `public static Resolution AssistantTarget.resolve(String flattenedComponent)`
  - `static volatile AssistantTarget GeminiBridgeService.currentTarget`
  - `static String GeminiBridgeService.readDefaultAssistant(Context)`, which returns null when blocked.

- [ ] **Step 1: Write the failing checks** (`AssistantTargetChecks.main`, the same style as `ReadinessChecks`):
```java
check(resolve("com.openai.chatgpt/com.openai.feature.assistant.impl.AssistantVoiceInteractionService").target == CHATGPT, "chatgpt");
check(resolve("com.google.android.googlequicksearchbox/com.google.android.voiceinteraction.GsaVoiceInteractionService").target == GEMINI, "google app");
check(resolve("com.google.android.apps.bard/x.Y").target == GEMINI, "gemini app");
check(resolve("com.execos.voice/.assistant.MonicaVoiceInteractionService").target == UNSUPPORTED, "monica unsupported");
check(resolve(null).target == GEMINI && resolve(null).reason.equals("couldn't read default"), "unreadable -> gemini");
check(resolve("").target == GEMINI, "empty -> gemini");
check(resolve("com.openai.chatgpt").target == CHATGPT, "package only");
check(CHATGPT.hudLabel().equals("ChatGPT") && GEMINI.hudLabel().equals("Gemini Live"), "labels");
System.out.println("PASS 8 assistant target cases");
```
- [ ] **Step 2:** Run `./gradlew :shared:assistantTargetChecks`. Expected: compile failure, because `AssistantTarget` doesn't exist yet.
- [ ] **Step 3: Implement `AssistantTarget`.** The package is the text before `/`. Reasons are `"default assistant: <pkg>"`, `"couldn't read default"` and `"unsupported: <pkg>"`.
- [ ] **Step 4:** Run `./gradlew :shared:assistantTargetChecks :shared:check`. Expected: `PASS 8 assistant target cases`, and the existing checks still pass.
- [ ] **Step 5: Wire it into the phone app.**
  - At the top of the `start_session` branch (after the replay guard), set `currentTarget = AssistantTarget.resolve(readDefaultAssistant(this)).target` and log the reason with `addLog`.
  - If `UNSUPPORTED`: call `sendHudStatusForCapture(captureId, "ERROR", "<unsupported message>")` and return before `requestSnapshot`.
  - `sendHudJson` adds `obj.put("assistant", currentTarget.hudLabel())` on every frame.
  - `MainActivity` shows `"Assistant: " + label + " (" + reason + ")"` in the status area.
- [ ] **Step 6 (only if Task 1 found `BLOCKED`):** add a two-option picker (Gemini or ChatGPT) to MainActivity, stored in prefs key `assistant_override`. `readDefaultAssistant` returns the matching package when the override is set.
- [ ] **Step 7:** Run `./build.sh` (with `ANDROID_HOME=.storage/scratch/android-sdk`). Expected: `=== DONE ===`.
- [ ] **Step 8: Commit.** Message: `Detect the phone's default assistant at session start`.

### Task 3: ChatGPT flow state machine (pure logic)

**Files:**
- Create: `shared/com/kailor/rokidgemini/proto/ChatGptFlow.java`
- Create: `tests/unit/com/kailor/rokidgemini/proto/ChatGptFlowChecks.java`
- Modify: `shared/build.gradle` (register `chatGptFlowChecks`)

**Interfaces:**
- Produces:
  - `public enum ChatGptFlow.Stage { OPENING, STARTING_VOICE, VOICE_RUNNING, ATTACHING, SENT, LIVE, ENDED, FAILED }`
  - `public final class ChatGptFlow`, with:
    - constructor `ChatGptFlow(int seq, long captureId, long startedAtMs)`
    - `Stage stage()`
    - `Action onObservation(int seq, long captureId, boolean composerVisible, boolean voiceNotificationPresent, boolean photoInConversation, long nowMs)`
    - `void onRefreshRequested(int seq, long captureId)`, which moves `LIVE` back to `ATTACHING` for a fresh photo
    - `void onEnd()`
  - `public enum ChatGptFlow.Action { NONE, TAP_START_VOICE, ATTACH_AND_SEND_PHOTO, SIGNAL_READY, REPORT_ERROR, HANG_UP }`
  - Timeouts: `VOICE_TIMEOUT_MS = 12000`, `PHOTO_TIMEOUT_MS = 15000`.

- [ ] **Step 1: Write the failing checks.** Each case is a named `check(...)`:
  - `happyPath`: OPENING with composer visible → `TAP_START_VOICE`. Then the voice notification is present → `ATTACH_AND_SEND_PHOTO`. Then the photo is in the conversation → `SIGNAL_READY`, and the stage is `LIVE`.
  - `staleSessionIgnored`: an observation with a different seq or captureId returns `NONE` and doesn't change the stage.
  - `noPhotoBeforeVoice`: composer visible and no voice notification never returns `ATTACH_AND_SEND_PHOTO`.
  - `photoNotConfirmedNoReady`: after `ATTACH_AND_SEND_PHOTO`, with no photo for 15001 ms → `REPORT_ERROR`, the stage is `FAILED`, and `SIGNAL_READY` is never returned.
  - `timeoutBeforeVoiceFails`: no voice notification 12001 ms after start → `REPORT_ERROR`.
  - `refreshKeepsVoice`: in `LIVE`, `onRefreshRequested(sameSeq, sameCapture)` with the voice notification still present → `ATTACH_AND_SEND_PHOTO`, never `TAP_START_VOICE`.
  - `endHangsUp`: in `LIVE`, `onEnd()` makes the next observation return `HANG_UP` while the voice notification is present, then `NONE` once it's gone, and the stage is `ENDED`.
- [ ] **Step 2:** Run `./gradlew :shared:chatGptFlowChecks`. Expected: compile failure.
- [ ] **Step 3:** Implement `ChatGptFlow` to satisfy the checks. It has no Android imports.
- [ ] **Step 4:** Run `./gradlew :shared:check`. Expected: `PASS 7 chatgpt flow cases`, and the others still pass.
- [ ] **Step 5: Commit.** Message: `Add the ChatGPT voice session state machine`.

### Task 4: Voice notification listener (lock-safe voice state and hang up)

**Files:**
- Create: `phone-app/src/com/kailor/rokidgemini/phone/ChatGptVoiceNotificationListener.java`
- Modify: `phone-app/AndroidManifest.xml` (a service with `BIND_NOTIFICATION_LISTENER_SERVICE` and `android:exported="true"`)
- Modify: `phone-app/src/com/kailor/rokidgemini/phone/MainActivity.java` (a setup button opening `Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS`, with a status line)
- Modify: `docs/INSTALLATION.md` (a ChatGPT setup section: set ChatGPT as default assistant, grant GlassBridge notification access)

**Interfaces:**
- Produces:
  - `static boolean ChatGptVoiceNotificationListener.isVoiceRunning()`: true while a `com.openai.chatgpt` notification on channel `voice_mode_ongoing` is posted.
  - `static boolean ChatGptVoiceNotificationListener.hangUp()`: sends the `PendingIntent` of the action titled `Hang Up`. It returns false if there's no listener or no such notification.
  - `static boolean ChatGptVoiceNotificationListener.isEnabled(Context)`

- [ ] **Step 1: Implement it.** Track the active `StatusBarNotification` through `onNotificationPosted`, `onNotificationRemoved` and `onListenerConnected` (scan `getActiveNotifications()`). Filter on package and channel only, and log nothing about other apps' notifications.
- [ ] **Step 2:** Run `./build.sh`. Expected: `=== DONE ===`.
- [ ] **Step 3: On-device check (Pixel 4).**
  1. Install the phone APK, then run `adb shell cmd notification allow_listener com.kailor.rokidgemini.phone/com.kailor.rokidgemini.phone.ChatGptVoiceNotificationListener`.
  2. Start ChatGPT voice by hand and lock the phone.
  3. Trigger `hangUp()` through the scenario-variant debug path if one exists. Otherwise use a temporary log-only button in MainActivity, removed before the commit.
  - Expected: the `dumpsys notification` count for `channel=voice_mode_ongoing` drops to 0, and `dumpsys audio` shows `rec stop ... pack:com.openai.chatgpt`.
- [ ] **Step 4: Commit.** Message: `Watch and end ChatGPT voice through its notification`.

### Task 5: Handoff branch and ChatGPT driver

**Files:**
- Create: `phone-app/src/com/kailor/rokidgemini/phone/ChatGptVoiceDriver.java`
- Modify: `phone-app/src/com/kailor/rokidgemini/phone/SnapshotHandoffActivity.java` (branch in `launchGemini()` → rename the call site to `launchAssistant()`, keep the Gemini body unchanged)
- Modify: `phone-app/src/com/kailor/rokidgemini/phone/GeminiAutoShareAccessibilityService.java` (the sweep delegates to the driver when `currentTarget == CHATGPT` and the root package is `com.openai.chatgpt`; otherwise the code path is unchanged)
- Modify: `phone-app/res/xml/accessibility_service_config.xml` (append `,com.openai.chatgpt` to `packageNames`)

**Interfaces:**
- Consumes:
  - `ChatGptFlow` (Task 3)
  - `ChatGptVoiceNotificationListener.isVoiceRunning()` and `hangUp()` (Task 4)
  - `GeminiBridgeService.currentTarget` (Task 2)
  - `GeminiBridgeService.isCurrentCapture(seq, captureId)`, `sendHudStatusForCapture` and `sendHudCaptionForCapture` (existing)
- Produces:
  - `static void ChatGptVoiceDriver.prepare(int seq, long captureId, Uri snapshotUri)`
  - `static void ChatGptVoiceDriver.refresh(int seq, long captureId, Uri snapshotUri)`
  - `static void ChatGptVoiceDriver.end(String reason)`
  - `void ChatGptVoiceDriver.onSweep(AccessibilityNodeInfo root)`, which the service calls each sweep
  - `static boolean ChatGptVoiceDriver.isLive()`

- [ ] **Step 1: Handoff branch.** When `currentTarget == CHATGPT`, launch the `com.openai.chatgpt` launcher intent, then call `ChatGptVoiceDriver.prepare(seq, captureId, uri)` if the driver isn't live, or `refresh(...)` if it is. The Gemini branch stays as today's code.
- [ ] **Step 2: Driver actions** map `ChatGptFlow.Action` to UI.
  - `TAP_START_VOICE`: click the node with desc `Start a voice conversation`.
  - `ATTACH_AND_SEND_PHOTO`: start the Task 1-proven `ACTION_SEND` share of the snapshot URI into `com.openai.chatgpt/.MainActivity`. Then `ACTION_SET_TEXT` the constraint line into `Ask ChatGPT` and click send.
    - Send-button detection: the clickable node right of the composer after text is set. Record the selector found on device in a code comment.
    - Photo confirmation: the conversation shows an image node newer than the session start.
  - `SIGNAL_READY`: `sendHudStatusForCapture(captureId, "LIVE", "ChatGPT is listening")`.
  - `REPORT_ERROR`: `sendHudStatusForCapture(captureId, "ERROR", "ChatGPT didn't start — open ChatGPT on the phone")`.
  - `HANG_UP`: `hangUp()`, falling back to clicking desc `End`.
- [ ] **Step 3: Captions.** In `LIVE`, the newest assistant message text that changed goes to `sendHudCaptionForCapture(captureId, "LIVE", text)`. The newest user transcript is passed to `isVisualRequest`. A match calls `GeminiBridgeService.requestVoiceSnapshot()`.
- [ ] **Step 4:** Run `./build.sh`. Expected: `=== DONE ===`. Run `python3 scripts/check_release_boundary.py --expect production dist/rokid-gemini-phone.apk`. Expected: pass.
- [ ] **Step 5: On-device check, unlocked (Pixel 4, ChatGPT default, glasses connected to the Pixel 4).**
  1. Temple gesture → the logs show TAP_START_VOICE, then ATTACH_AND_SEND_PHOTO, then SIGNAL_READY → two beeps.
  2. Ask "what do you see?" → the spoken answer matches the scene, and the HUD shows the reply text.
- [ ] **Step 6: Commit.** Message: `Run the ChatGPT voice path when ChatGPT is the default assistant`.

### Task 6: Pocketed operation and every way a session ends

**Files:**
- Modify: `phone-app/src/com/kailor/rokidgemini/phone/GeminiAutoShareAccessibilityService.java` (run `backgroundTrigger.ensureRunning()` when `ChatGptVoiceDriver.isLive()` and ChatGPT's UI is not visible. The match callback calls `GeminiBridgeService.requestVoiceSnapshot()` without `cancel()`. The Gemini `stage == 4` condition is unchanged.)
- Modify: `phone-app/src/com/kailor/rokidgemini/phone/GeminiBridgeService.java`:
  - in `stop_session` and in the link-loss `finally` block, call `ChatGptVoiceDriver.end("stop_session" | "link_lost")`;
  - `acceptJpeg` → `shareSnapshot` keeps routing to the handoff, which picks `refresh` in Task 5.

- [ ] **Step 1:** Implement the two modifications above.
- [ ] **Step 2:** Run `./build.sh`. Expected: `=== DONE ===`.
- [ ] **Step 3: On-device check, pocketed (Pixel 4 locked, screen off).**
  1. Temple → beeps → "what do you see?" → the answer matches.
  2. Show a different scene and say "look at this" → a fresh photo appears in the same ChatGPT conversation, and the answer reflects the new scene.
  3. Take off and fold the glasses → within 5 s, `dumpsys notification` has no `voice_mode_ongoing`, and `dumpsys audio` shows `rec stop` for ChatGPT.
  4. Repeat step 1, then turn off the glasses' Bluetooth (`adb -s 192.168.86.245:5555 shell cmd bluetooth_manager disable`) → the same hang-up evidence. Re-enable the glasses' Bluetooth afterward.
- [ ] **Step 4: Commit.** Message: `Keep ChatGPT working with the phone pocketed and end it on every exit`.

### Task 7: Glasses HUD names the assistant

**Files:**
- Create: `shared/com/kailor/rokidgemini/proto/HudStatusText.java`
- Create: `tests/unit/com/kailor/rokidgemini/proto/HudStatusTextChecks.java`
- Modify: `shared/build.gradle` (register `hudStatusTextChecks`)
- Modify: `glasses-app/src/com/kailor/rokidgemini/glasses/LiveSessionActivity.java` (`handleHudJson` reads the optional `assistant` field into a field defaulting to `"Gemini Live"`; `updateSubtleStatus` uses `HudStatusText.format`)

**Interfaces:**
- Produces: `public static String HudStatusText.format(String assistantLabel, boolean paused, boolean liveReady, String phoneState)`

- [ ] **Step 1: Write the failing checks.**
  - `format("ChatGPT", false, true, "LIVE")` equals `"● ChatGPT"`.
  - `format(null, false, true, "")` equals `"● Gemini Live"`.
  - `format("", true, false, "")` equals `"○ Gemini Live · CAM OFF"`.
  - `format("ChatGPT", false, false, "OFFLINE")` equals `"○ ChatGPT · Reconnecting"`.
- [ ] **Step 2:** Run `./gradlew :shared:hudStatusTextChecks`. Expected: compile failure.
- [ ] **Step 3:** Implement it, matching today's strings exactly for Gemini.
- [ ] **Step 4:** Run `./gradlew :shared:check` and `./build.sh`. Expected: all checks pass and `=== DONE ===`.
- [ ] **Step 5: On-device check.** Install as the side-by-side Fold Test build, using the existing repackaging recipe from PR #9. A ChatGPT session shows `● ChatGPT`, and a Gemini session shows `● Gemini Live`.
- [ ] **Step 6: Commit.** Message: `Show which assistant is live on the glasses HUD`.

### Task 8: Gemini regression and unsupported default

- [ ] **Step 1: Pixel 9 (Gemini default), pocketed.** Run today's flow: temple → beeps → question answered → "look at this" refresh → fold ends the session. Expected: identical behavior, and the logs show `default assistant: com.google.android.googlequicksearchbox`.
- [ ] **Step 2: Pixel 4 with Monica as default** (`adb shell cmd role add-role-holder android.app.role.ASSISTANT com.execos.voice 0`). Temple → the HUD shows the unsupported message, and no ChatGPT or Gemini UI opens. Restore ChatGPT as the default afterward.
- [ ] **Step 3:** Update `docs/ARCHITECTURE.md` with a short "Assistant targets" section covering the resolver, ChatGPT driver, notification listener, and data boundary (ChatGPT processes photos under the user's OpenAI account). Update the PR description with the Task 1 results and the on-device evidence from Tasks 5–8.
- [ ] **Step 4: Commit.** Message: `Document assistant targets and record device evidence`.
