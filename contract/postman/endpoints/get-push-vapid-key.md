# GET /push/vapid-key

Returns the server's VAPID public key. The web app passes it to `pushManager.subscribe` as `applicationServerKey` before it saves the subscription with `POST /push/subscriptions`. The private key never leaves the server.

```
GET http://localhost:8080/push/vapid-key
```

## Headers

| Header          | Value                   |
| --------------- | ----------------------- |
| `Authorization` | `Bearer <access-token>` |

Edit before sending: the `access_token` from the last register, login or refresh response.

## Input body

None.

## Outputs

### 200 OK

The public key, base64url: an uncompressed P-256 point, 87 characters.

```json
{
  "public_key": "BEl62iUYgUivxIkv69yViEuiBIa-Ib9-SkvMeAtA3LFgDzkrxZJjSgSnfckjBJuBkr3qBUYIHBQFLXYp5Nksh8U"
}
```

### 401 Unauthorized

The access token is missing, invalid or expired.

Header: `Content-Type: application/problem+json`

```json
{
  "type": "about:blank",
  "title": "Unauthorized",
  "status": 401,
  "detail": "Sign in again.",
  "code": "unauthorized"
}
```

### 503 Service Unavailable

The server has no VAPID keys (`TRACEPAD_VAPID_PUBLIC_KEY` and `TRACEPAD_VAPID_PRIVATE_KEY` are empty), so it sends no backup pushes. Reminders still fire while a tab is open.

Header: `Content-Type: application/problem+json`

```json
{
  "type": "about:blank",
  "title": "Service Unavailable",
  "status": 503,
  "detail": "Reminders with the tab closed aren't set up on this server.",
  "code": "push_unavailable"
}
```
