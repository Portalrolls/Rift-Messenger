# MC-Messenger protocol notes

Compatibility research is based on the public source of the upstream desktop client.

## API origin

Production API base: `https://uprojects.site/client`. Messenger REST routes use the `/api/messenger` prefix. Authenticated requests use `Authorization: Bearer <messenger-session-token>`.

## Session exchange

The desktop client does not ship a universal static Bearer token. It obtains a Minecraft account credential through its Microsoft account authentication library, then exchanges it:

```http
POST /api/messenger/session
Content-Type: application/json

{"provider":"msa","accessToken":"<minecraft-account-access-token>","skinUrl":null}
```

The response contains a per-user Messenger session token and user object. The `accessToken` expected here is the credential accepted by MC-Messenger's session exchange. A generic Microsoft Graph access token is not interchangeable with a Minecraft Services token. Android must complete and validate the Microsoft → Xbox Live → XSTS → Minecraft Services chain before enabling this flow.

## Confirmed API routes

| Method | Route | Purpose |
|---|---|---|
| GET | `/conversations?limit=100` | Conversation list |
| GET | `/conversations/{id}` | Conversation details |
| GET | `/conversations/{id}/channels` | Server/group channels |
| GET | `/conversations/{id}/messages?limit=50&before={timestamp}&channelId={id}` | Message history |
| POST | `/conversations/{id}/messages` | Send a message |
| POST | `/conversations/dm` | Open/create a direct conversation |
| GET | `/friends` | Friend list |
| GET | `/rtc-config` | ICE configuration |
| GET | `/stream?token={session-token}` | Server-sent events |
| POST | `/conversations/{id}/signals` | WebRTC signaling |
| POST | `/conversations/{id}/voice/{channelId}/join` | Join voice channel |

Realtime chat notifications use Server-Sent Events, not a single WebSocket for all chat traffic. Voice media uses WebRTC; signaling is carried through Messenger API requests/events.

## Security requirements

- Never commit Microsoft, Xbox, Minecraft, or Messenger credentials.
- Never embed a shared Bearer token in the APK.
- Use an application registration owned by Rift and the correct Android redirect configuration.
- Store only the returned Messenger session in Android Keystore-backed encrypted storage.
- Use the Authorization header for normal API calls; never log tokens or authenticated URLs.
- Clear the local session on sign-out and when the server rejects the session.
