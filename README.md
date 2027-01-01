# Rift Messenger

Native Android companion for MC-Messenger. Rift Messenger is a mobile-first communication client; it does not launch Minecraft.

## Implemented Android features

- Native Jetpack Compose mobile UI with the Rift charcoal/red theme and original upstream SVG action icons.
- Microsoft public-client sign-in via MSAL, then Microsoft → Xbox Live → XSTS → Minecraft Services authentication.
- Per-user MC-Messenger session exchange and encrypted Android Keystore-backed token storage.
- Direct messages, conversation lists, friends, incoming/outgoing friend requests, presence status and profiles.
- Message history, reply, edit, reactions, pin/unpin, local favourites, local "delete for me", copy text/ID, forward to a friend and report with a reason.
- File, image and video attachments; local AAC/M4A voice notes.
- Installed sticker inventory and catalogue, sticker-pack controls, sticker IDs and Lottie sticker playback.
- Server/group channel lists, categories, channel creation, server invites and join-by-invite.
- Member list, role list, role creation/deletion, permission checkboxes and role assignment.
- Member moderation actions: kick, ban and timed mute. The upstream server remains authoritative for permissions.
- Server-Sent Events for live messages, presence and voice signalling.
- Native WebRTC audio-only direct calls and mesh voice rooms, including ICE exchange, incoming-call permission, mute, speaker routing and hangup.

## Backend

Production API base: `https://uprojects.site/client`. Messenger routes are under `/api/messenger`. Authenticated REST requests use a per-user Messenger session in the Authorization header; no shared desktop Bearer token is embedded in the APK.

## Microsoft app registration setup

Rift must use its own Microsoft public-client application registration. Do not copy a desktop client's credential or ship any user access token in the APK.

1. Register an Android app for **personal Microsoft accounts** in Microsoft Entra.
2. Add the Android platform using package name `app.rift.messenger`.
3. Generate the signing hash for the debug key and register `msauth://app.rift.messenger/<SIGNATURE_HASH>` as its redirect URI.
4. Put the public Application (client) ID and redirect URI in `app/src/main/res/raw/msal_config.json`.
5. Replace `REPLACE_WITH_SIGNATURE_HASH` in `AndroidManifest.xml` with the same signing hash.
6. Enable public-client authentication. No client secret belongs in the Android app.

**The repository deliberately contains placeholders for the Client ID and signature hash.** Until the owner registers the app and fills those two values, Microsoft sign-in cannot complete.

## Build

Open the project in Android Studio with JDK 17 and Android SDK 37, sync Gradle 9.3.1 / Android Gradle Plugin 9.1.1, complete the MSAL registration steps above, then run the `app` configuration.

GitHub Actions builds a debug APK and uploads it as the `rift-messenger-debug` workflow artifact on each push to `main`.

## Known integration boundary

The Android app contains the client flows and upstream API calls, but final production validation still requires a registered Microsoft app, real MC-Messenger test accounts, API permission checks, and tests on physical Android devices. Background push notifications and background/lock-screen call presentation are not part of this debug milestone.

## Attribution

MC-Messenger protocol compatibility and the included messenger action icons are based on the public source of [studioberry-hub/client](https://github.com/studioberry-hub/client), maintained by Undefined Studio. See `NOTICE.md` and `licenses/MC-MESSENGER-LICENSE.txt`; preserve upstream notices and license conditions in derivative distributions.
