# Rift Messenger

Native Android companion for MC-Messenger. Rift Messenger is a mobile-first communication client; it does not launch Minecraft.

## Implemented Android features

- Native Jetpack Compose mobile UI with the Rift charcoal/red theme and original upstream SVG action icons.
- Microsoft public-client sign-in with PKCE, then Microsoft → Xbox Live → XSTS → Minecraft Services authentication.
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

## Microsoft sign-in

Rift uses the native authorization code + PKCE flow with a loopback redirect, then Xbox Live, XSTS and Minecraft Services. The client ID (`app/build.gradle.kts`) is Prism Launcher's public one, so Microsoft's consent screen shows Prism Launcher. Prism asks forks and other apps to register their own ID; replace it before wider distribution. The Minecraft access token is sent to the MC-Messenger server to create a session.

## Build

JDK 17, Android SDK 37, Gradle 9.3.1. GitHub Actions uploads `rift-messenger-release` and `rift-messenger-debug` artifacts on pushes and pull requests to `main`.

For a stable release signature, add the repository secrets `RIFT_KEYSTORE_BASE64`, `RIFT_KEYSTORE_PASSWORD`, `RIFT_KEY_ALIAS` and `RIFT_KEY_PASSWORD`. Without them the release APK is signed with a temporary debug key.

## Known integration boundary

The Android app contains the client flows and upstream API calls, but final production validation still requires a registered Microsoft app, real MC-Messenger test accounts, API permission checks, and tests on physical Android devices. Background push notifications and background/lock-screen call presentation are not part of this version.

## Attribution

MC-Messenger protocol compatibility and the included messenger action icons are based on the public source of [studioberry-hub/client](https://github.com/studioberry-hub/client), maintained by Undefined Studio. See `NOTICE.md` and `licenses/MC-MESSENGER-LICENSE.txt`; preserve upstream notices and license conditions in derivative distributions.
