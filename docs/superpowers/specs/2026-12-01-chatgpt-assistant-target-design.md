# ChatGPT as a second GlassBridge assistant

Date: 2026-12-01 · Status: approved; **revised 2026-12-01: Muse first (below), ChatGPT later**

## Revision: Muse first (maintainer direction, 2026-12-01)

The maintainer redirected the work to **Meta Muse** (`com.facebook.aura`). The selection design is unchanged: GlassBridge follows the phone's default assistant. Muse is the first new target, and ChatGPT is deferred. ChatGPT silently drops photos shared while its voice is running (verified), so it can't meet goal 2 ("look at this") without the photo picker.

Verified on the Pixel 4 XL with Muse 17.0.0.20.160:
- **Full chain, proven with the real glasses.** Temple gesture → glasses photo → GlassBridge (spike `spike/muse-full-chain`) → `ACTION_SEND` to `com.facebook.aura/.share.AuraShareIntentHandlerActivity` during a live Muse call → the photo lands in the call's composer and uploads in about 0.3 s → send → Muse describes the scene by voice **in the glasses**. Starting the call and tapping send were manual. Automating them is this build.
- **Default assistant.** `com.facebook.aura/.assist.HatchVoiceInteractionService`, read from `Settings.Secure "assistant"`.
- **Audio.** Muse routes its call to the glasses' Bluetooth call link (SCO) itself. GlassBridge does no routing.
- **Lock-safe status and hang-up.** The call notification uses channel `aura_voice_call_v2`, titled with the agent's name (for example "Jackie"), with actions `Mute` and `Hang Up` (service `PendingIntent`s). The call continues while the phone is locked.
- **UI content-descriptions.** `Start voice call`, `Add attachment`, `Message`, `Voice input`. First-run sheets: `Dismiss`, `Close sheet`, and the voice intro button "Talk to Muse". The send button after attaching a photo is the blue arrow at the right of the composer. The builder records its selector.
- **Setup Muse needs once:** sign-in, an age check (done by the user) and microphone permission.

Everything below that says "ChatGPT" now applies to Muse, with Muse's names and the routes above. Fresh photos mid-conversation use the same share route as the first photo; no picker or MediaStore is needed. The ChatGPT target is a follow-up that reuses the same plumbing.

## Intent

The wearer can use the Rokid temple gesture with either Gemini Live or ChatGPT voice. GlassBridge picks the assistant from the phone's own **default digital assistant** setting, with no separate app setting. If the default is Gemini/Google, today's Gemini path runs unchanged. If it is ChatGPT, the new ChatGPT path runs.

**Why:** the maintainer wants users to choose their assistant. "Visual is the key, voice is table stakes": the assistant must see what the wearer is looking at, and the conversation must be spoken.

## Goals

1. When ChatGPT is the phone's default assistant, a temple gesture captures a glasses photo, opens a ChatGPT voice conversation, and puts the photo into it. The wearer hears ChatGPT's voice and can ask about what they see.
2. A spoken visual request during the conversation (the same phrases as `isVisualRequest`, for example "what about now", "look at this") captures a fresh glasses photo and adds it to the same live ChatGPT conversation.
3. ChatGPT's replies show as HUD captions, as Gemini's do today.
4. The Gemini path's behavior and tests stay unchanged.
5. The phone app shows which assistant it detected and why. When the default is neither supported assistant, it shows a clear unsupported state instead of guessing.
6. **Pocketed and locked, as with Gemini (maintainer decision).** The whole flow works with the Pixel in a pocket, locked, and the screen off: start, fresh photos on request, hearing replies, and ending the session. A flow that only works with ChatGPT showing on an unlocked phone does not meet the bar.

## Non-goals

- **OpenAI dots (for example "Donna").** These are planned as a follow-up. The spike showed that a dot call ends when the call screen is left to attach a photo, so dots need a "photo first, then call" flow and a way to pick which dot. That is a separate design.
- iPhone support. The phone app is Android-only, iOS can't change the default assistant, and the Rokid "phone assistant" mode only reaches Siri.
- Rokid's firmware "phone assistant" mode (HFP voice recognition). On Android it opens the `VOICE_COMMAND` handler (Google or Alexa), not the default assistant.
- Muse or other assistants. The detection result must make adding one a contained change, but none are built now.
- Any OpenAI API use. ChatGPT runs in the user's installed, signed-in ChatGPT app under their account.

## Anti-goals

These would make the feature a failure even if it technically works:

- Sending a stale or previous-session photo to ChatGPT, or the photo landing in a chat other than the active voice conversation.
- Leaving ChatGPT's microphone open after the glasses session ends, or the wearer hearing nothing while the HUD says ready.
- Regressing Gemini: Gemini users must see no change.
- Automating anywhere outside the ChatGPT app. The accessibility service must stay scoped to the selected assistant's packages, as it is for Google today.

## Constraints and facts (verified 2026-12-01)

Verified on a Pixel 4 XL (Android 13, ChatGPT 1.2026.314) and a Pixel 9 Pro XL (Android 17):

- **Default assistant lookup.** The default is stored in `Settings.Secure` `"assistant"` (Pixel 4: `com.openai.chatgpt/…AssistantVoiceInteractionService`, Pixel 9: Google). Resolving `ACTION_ASSIST` returns the system chooser, so it can't be used. Readability of this hidden key from a third-party app targeting SDK 34 is **unverified** and is the first thing to test. Fallback: `RoleManager` can't name another app's role, so the fallback is an explicit picker in the phone app's setup screen, shown only if detection is impossible.
- **ChatGPT has no public "start voice" entry.** `ACTION_ASSIST` to ChatGPT's `AssistantProxyActivity` finishes immediately. Its launcher "Voice" shortcut URL is masked, and the code is obfuscated. A shell `KEYCODE_ASSIST` opens ChatGPT's assistant overlay, but an ordinary app can't inject keys.
- **Voice mode in the app works with photos, in this order:** open ChatGPT, tap the voice button (top right of the composer screen), then attach the photo and tap send *while voice is running*. ChatGPT then answered correctly by voice. A photo left unsent in the composer is **not** seen by voice ("I don't have the picture yet").
- **Photo sharing.** ChatGPT accepts `ACTION_SEND image/*` into `MainActivity`. A shell-granted MediaStore URI failed to upload ("An error has occurred"). Whether GlassBridge's `SnapshotProvider` grant works is **unverified**. The fallback is attaching through ChatGPT's **+ → Photos** picker, which works but needs the photo in MediaStore and more UI steps.
- **Readable UI.** In voice mode, the conversation text (user transcript and assistant reply) is readable through accessibility once voice is shown in the minimized, in-chat form. Useful content-descriptions include `End` (end voice), `Voice settings`, and `Close`. The full-screen orb view shows no captions.
- **Audio.** ChatGPT voice uses `USAGE_VOICE_COMMUNICATION` and `MODE_IN_COMMUNICATION`, so with the glasses connected it should route over the Bluetooth call (SCO) link. This is unverified with the glasses.

## Approaches considered

1. **Photo into a new ChatGPT voice conversation (chosen).** Mirrors the Gemini path: handoff activity → ChatGPT → accessibility drives voice and photo sending and reads captions. Each visual request adds a fresh photo to the same conversation. It depends on ChatGPT's UI, as the Gemini path depends on Gemini's.
2. **Photo into a dot, then call.** It gets the dot's memory and apps. It's deferred because a new photo means a new call, and the dot UI is the newest and least stable.
3. **Photo plus transcribed question as a text message, answer read aloud.** It's the easiest to automate, but it isn't a real voice conversation, which fails "voice is table stakes."

The maintainer picked ChatGPT first, then dot.

## Design

**Assistant selection (phone app).** A small `AssistantTarget` resolver reads the default assistant's package at each session start (not cached across sessions) and maps it as follows:

- `com.google.android.googlequicksearchbox` or `com.google.android.apps.bard` → `GEMINI`
- `com.openai.chatgpt` → `CHATGPT`
- anything else → `UNSUPPORTED`

On `UNSUPPORTED`, the glasses HUD shows "Set Gemini or ChatGPT as the phone's default assistant." MainActivity shows the detected target.

**Handoff.** `SnapshotHandoffActivity` branches on the target after keyguard dismissal. The Gemini branch keeps today's code unchanged. The ChatGPT branch launches ChatGPT's main activity, and a new ChatGPT automation component takes over.

**ChatGPT automation.** This is a separate accessibility state machine (its own class) scoped to `com.openai.chatgpt` and gated by the same session sequence and capture ID rules. Stages:

1. Wait for the composer screen.
2. Tap the voice control.
3. Confirm voice is running.
4. Attach the current snapshot, through the share intent if that works, otherwise + → Photos.
5. Tap send while voice runs.
6. Confirm the photo appears in the conversation.
7. Send the ready state to the glasses (two beeps).
8. While running, read the newest assistant message for HUD captions and the newest user transcript for `isVisualRequest`. A visual request triggers `requestVoiceSnapshot()`, and that photo is attached and sent the same way.
9. On glasses session end, tap `End`.

The existing Gemini accessibility service class either stays the single registered service and delegates by package, or both live under one service. Which one is the builder's call, but Gemini behavior must not change.

**Ready signal.** The glasses get "ready" only after ChatGPT voice is confirmed running **and** the current photo is confirmed sent. This matches the rule that readiness is confirmed by the phone helper.

**Pocketed and locked operation.** The phone locks once ChatGPT is shown. ChatGPT's "background conversations" keep voice running, but accessibility can't reach ChatGPT's UI.
- **Visual requests while locked** reuse `BackgroundVisualTrigger`, the on-device speech path. It's generalized so it isn't tied to Gemini's stage 4 and can run for the ChatGPT target. Its current safeguards still apply.
- **Each fresh photo** goes back through `SnapshotHandoffActivity`. That activity dismisses a trusted keyguard, brings ChatGPT forward, attaches and sends the photo, and lets the phone lock again. This is the same pattern the Gemini path uses for each new photo.
- **Ending the session must not depend on tapping `End` in the UI.** The preferred approach is the action button on ChatGPT's ongoing voice notification, triggered through GlassBridge's notification access. The fallback is a keyguard handoff that taps `End`. It's triggered by the glasses session ending, `stop_session`, **and** a Bluetooth link loss. Today a link loss doesn't stop the session, so the ChatGPT path must add that. Verification: `dumpsys audio` shows no ChatGPT recording after the end.
- **Captions while locked** are best effort, from whatever ChatGPT exposes, such as its notification or nodes visible over the keyguard. Audio is the requirement. If captions are unavailable, the HUD shows the state, never a stale reply.

**Decisions made by the designer (the maintainer can override any of them):**
- **Fresh photo mid-conversation:** each new photo is sent with a short line ("Here's what I'm looking at now"), so ChatGPT answers about the new scene and not the old one. The first photo goes the same way.
- **Unreadable or empty default assistant:** fall back to `GEMINI` (today's behavior), so Gemini users see no change. The app shows "assistant: Gemini (couldn't read default)". A setup picker appears only if reading is blocked on a supported Android version.
- **Photo hand-off:** a go/no-go check of `SnapshotProvider` share into ChatGPT is the first build step. Writing the photo to MediaStore, or driving the system photo picker, needs the maintainer's OK first, because gallery backup apps (Google Photos) could upload it.
- **Audio route:** GlassBridge doesn't steer phone-wide audio routing in v1. The ready beeps wait for confirmed voice. If ChatGPT audio doesn't reach the glasses, the builder stops and reports.
- **HUD label:** the glasses HUD names the active assistant ("ChatGPT" or "Gemini Live"). The name comes from a new optional field in the phone-to-glasses HUD message. Older glasses builds ignore it and keep showing "Gemini Live".

## Verification

- Unit: the resolver mapping, including unknown and missing values. Run `isVisualRequest` reuse through the existing tests.
- On-device (Pixel 4, ChatGPT default, **phone locked in a pocket**), with this pass bar: temple gesture → two beeps → wearer asks "what do you see" → ChatGPT's spoken answer matches the scene, and HUD captions show the reply. Then "look at this" with a different scene → a fresh photo appears in the same conversation and the answer reflects the new scene. Then end the session → ChatGPT voice ends and the mic is released, checked with `dumpsys audio`.
- On-device regression (Pixel 9, Gemini default): today's Gemini flow passes unchanged.
- Unsupported default (for example Monica) → clear HUD and app message, and no automation runs.

## Left to the builder

- Exact accessibility node selectors for ChatGPT, using content-descriptions where they exist and positions only as a last resort.
- Whether sharing through `SnapshotProvider` works, or the MediaStore + Photos path is needed. If the MediaStore path is needed, the photo must be deleted after it's sent.
- Service structure for Gemini and ChatGPT automation, within the "Gemini unchanged" constraint.

## Open risks

- ChatGPT UI changes break the automation, as with Gemini. Mitigation: selectors in one place, plus an on-device smoke test.
- Glasses audio route for ChatGPT voice (SCO) is untested.
- Hidden secure setting readability on Android 17 is unknown. If it's blocked, the setup picker is the fallback.
