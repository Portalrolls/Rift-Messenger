# Rift Messenger

Native Android companion for MC-Messenger. Rift Messenger is a mobile-first communication client; it does not launch Minecraft.

## Project goals
- Microsoft sign-in using an app-owned OAuth registration.
- Exchange the authenticated Minecraft account credential with the MC-Messenger session endpoint.
- Direct messages, groups, servers, text channels, presence and realtime updates.
- Voice calls and voice channels using WebRTC.
- Secure local session storage backed by Android Keystore.
- A native Jetpack Compose interface adapted for phones and tablets.

## Current implementation
This repository is being built in phases. The first milestone establishes the Android app, visual shell, API transport and secure token storage. Features are enabled only when their protocol and authentication flows have been implemented and tested.

## Backend
The current MC-Messenger client uses the API base `https://uprojects.site/client` and the `/api/messenger` API namespace. The Android app keeps the base URL configurable for development, while production defaults to the official endpoint.

## Authentication and secrets
Rift Messenger does **not** extract, embed or ship a bearer token from the desktop client. Microsoft sign-in must happen in the Android app through an OAuth flow registered for this application. The resulting account credential is exchanged through `POST /api/messenger/session`; the returned Messenger session token is stored locally using Android Keystore encryption and is never committed to source control.

Before enabling Microsoft sign-in, configure an application registration and its redirect URI. Do not paste client secrets or user tokens into the repository.

## Build
Open the project in Android Studio with JDK 17 and Android SDK 36, then sync the Gradle project and run the `app` configuration.

## Attribution
MC-Messenger protocol compatibility is based on public integration points observed in [studioberry-hub/client](https://github.com/studioberry-hub/client). Rift Messenger is an independent Android client and retains attribution to the upstream project. Upstream logos, screenshots, fonts and icon assets will be integrated only with the applicable permission and license notices preserved.
