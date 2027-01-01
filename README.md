# Rift Messenger

Native Android companion for MC-Messenger. Rift Messenger is a mobile-first communication client; it does not launch Minecraft.

## Implemented Android features

- Native Jetpack Compose mobile UI with the Rift charcoal/red theme and original upstream SVG action icons.
- Native Microsoft sign-in compatible with EML Lib 2.7.3's default Minecraft client ID, then Microsoft → Xbox Live → XSTS → Minecraft Services authentication.
- Per-user MC-Messenger session exchange and encrypted Android Keystore-backed token storage.
- Direct messages, conversation lists, friends, incoming/outgoing friend requests, presence status and profiles.
- Message history, reply, edit, reactions, pin/unpin, local favourites, local "delete for me", copy text/ID, forward to a friend and report with a reason.
- File, image and video attachments; local AAC/M4A voice notes.
- Installed sticker inventory and catalogue, sticker-pack controls, sticker IDs and Lottie sticker playback.
- Server/group channel lists, categories, channel creation, server invites and join-by-invite.
- Member list, role list, role creation/deletion, permission checkboxes and role assignment.
- Member moderation actions: kick, ban and timed mute. The upstream server remains authoritative for permissions.
- Built-in mod catalog: search across Modrinth and CurseForge (single source toggle, no duplicates), mods/modpacks/shaders/resource packs/plugins, project pages with description, versions and gallery, and .jar downloads to the device Downloads folder.
- Pixi agent with server tool calling (web search, page reading, GitHub, messenger actions) and colored action steps.
- Screen sharing in voice channels and direct calls (720p/30 without Prime, 1080p/60 with Prime).
- Per-category notification settings, background sync service and unread "New" markers in chats.
- Server-Sent Events for live messages, presence and voice signalling.
- Native WebRTC audio-only direct calls and mesh voice rooms, including ICE exchange, incoming-call permission, mute, speaker routing and hangup.

## Backend

Production API base: `https://uprojects.site/client`. Messenger routes are under `/api/messenger`. Authenticated REST requests use a per-user Messenger session in the Authorization header; no shared desktop Bearer token is embedded in the APK.

## Microsoft sign-in

Rift follows the Microsoft authentication flow used by EML Lib 2.7.3. It uses the library's default official Minecraft public client ID `00000000402b5328`, the `login.live.com/oauth20_authorize.srf` endpoint, the `https://login.live.com/oauth20_desktop.srf` callback and the `XboxLive.signin offline_access` scope. The returned Microsoft token is exchanged through Xbox Live and XSTS for a Minecraft Services token, then exchanged with MC-Messenger for a per-user messenger session.

EML Lib's `MicrosoftAuth` class itself requires Electron's `BrowserWindow` and cannot be loaded directly by a native Android app. Rift therefore implements the same Microsoft OAuth/token sequence with Android WebView and its Kotlin Xbox/Minecraft exchange; it does not bundle the Electron-only library or embed a client secret. The official client ID is public and is used only for this Microsoft OAuth flow, not as an API Bearer token.

## Build

JDK 17, Android SDK 37, Gradle 9.3.1. GitHub Actions uploads `rift-messenger-release` and `rift-messenger-debug` artifacts on pushes and pull requests to `main`.

For a stable release signature, add the repository secrets `RIFT_KEYSTORE_BASE64`, `RIFT_KEYSTORE_PASSWORD`, `RIFT_KEY_ALIAS` and `RIFT_KEY_PASSWORD`. Without them the release APK is signed with a temporary debug key.

## Known integration boundary

The Android app contains the client flows and upstream API calls. Final production validation still requires real MC-Messenger test accounts, API permission checks, and tests on physical Android devices. Background push notifications and background/lock-screen call presentation are not part of this version.

## Attribution

MC-Messenger protocol compatibility and the included messenger action icons are based on the public source of [studioberry-hub/client](https://github.com/studioberry-hub/client), maintained by Undefined Studio. See `NOTICE.md` and `licenses/MC-MESSENGER-LICENSE.txt`; preserve upstream notices and license conditions in derivative distributions.
