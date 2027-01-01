# Rift Messenger

Native Android companion for MC-Messenger. Rift Messenger is a mobile-first communication client; it does not launch Minecraft.

## Current milestone

- Native Jetpack Compose mobile shell using the Rift dark/red theme.
- Microsoft sign-in via MSAL Android (app-owned public-client registration).
- Microsoft → Xbox Live → XSTS → Minecraft Services token exchange.
- Per-user MC-Messenger session exchange via `POST /api/messenger/session`.
- Encrypted local Messenger session storage.
- API repository for conversations, message history, direct-message creation, friends, profiles, channel details, message edits, reactions, pins and deletes.
- Original MC-Messenger SVGs are used for bottom navigation, friends, invitations, server discovery, search, chat actions, pins, calls, channels, members, stickers, reactions and composer controls; attribution is recorded in `NOTICE.md`.

## Backend

Production API base: `https://uprojects.site/client`. Messenger routes are under `/api/messenger`.

## Microsoft app registration setup

Rift must use its own Microsoft public-client application registration. Do not copy a desktop client's shared credential or ship any user access token in the APK.

1. Register an Android app for **personal Microsoft accounts** in Microsoft Entra.
2. Add the Android platform using package name `app.rift.messenger`.
3. Generate the signing hash for the debug key and register the resulting `msauth://app.rift.messenger/<SIGNATURE_HASH>` redirect URI.
4. Put the public Application (client) ID and redirect URI in `app/src/main/res/raw/msal_config.json`.
5. Replace `REPLACE_WITH_SIGNATURE_HASH` in `AndroidManifest.xml` with the same signature hash.
6. Enable public-client authentication for the registration. No client secret belongs in the Android app.

MSAL is configured for the `consumers` identity authority and requests the Xbox Live sign-in scope needed by the Minecraft authentication chain. A Microsoft Graph token is not a Minecraft token.

## Session and token handling

The Microsoft access token is used only in memory to complete the Xbox/Minecraft exchange. The resulting Minecraft Services access token is exchanged with MC-Messenger. Only the returned **per-user Messenger session token** is stored, using encrypted Android preferences backed by Android Keystore. Normal API requests use the Authorization header. Tokens are never written to logs or source files.

## Build

Open this project in Android Studio with JDK 17 and Android SDK 37, sync Gradle 9.3.1 / Android Gradle Plugin 9.1.1, complete the MSAL registration steps above, then run the `app` configuration.

## Attribution

MC-Messenger protocol compatibility and the included messenger action icons are based on the public source of [studioberry-hub/client](https://github.com/studioberry-hub/client), maintained by Undefined Studio. See `NOTICE.md` and preserve upstream notices and license conditions in derivative distributions.
