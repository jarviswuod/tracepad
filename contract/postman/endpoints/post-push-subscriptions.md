# POST /push/subscriptions

Saves this browser's Web Push subscription for the device, in `web_push_subscriptions`. The local timer stays primary. When a reminder is due (not dismissed, not pushed yet, note not trashed), the server pushes it once to every subscription of the owner's devices and sets `reminders.push_sent_at`. Moving the reminder to a new time clears `push_sent_at`, so the new time is pushed too.

The endpoint belongs to one browser. Saving a known endpoint again moves it to the sending device with the new keys. Sending the same body twice changes nothing. A subscription the push service reports as gone (404 or 410) is removed, and the web app saves it again on its next start.

```
POST http://localhost:8080/push/subscriptions
```

## Headers

| Header          | Value                   |
| --------------- | ----------------------- |
| `Content-Type`  | `application/json`      |
| `Authorization` | `Bearer <access-token>` |

Edit before sending: the `access_token` from the last register, login or refresh response.

## Input body

Paste this into Postman under Body > raw > JSON. `endpoint` and `keys` are the fields of the browser's `PushSubscription.toJSON()`.

```json
{
  "device_id": "22222222-2222-4222-8222-222222222222",
  "endpoint": "https://fcm.googleapis.com/fcm/send/example-subscription-id",
  "keys": {
    "p256dh": "BNcRdreALRFXTkOOUHK1EtK2wtaz5Ry4YfYCA_0QTpQtUbVlUls0VJXg7A8u-Ts1XbjhazAkj7I99e8QcYP7DkM",
    "auth": "tBHItJI5svbpez7KI4CCXg"
  }
}
```

Edit before sending:

| Field         | What to change                                              |
| ------------- | ----------------------------------------------------------- |
| `device_id`   | The `device_id` you registered or logged in with.           |
| `endpoint`    | The browser's push address. Must start with `https://`.     |
| `keys.p256dh` | The browser's public key from the subscription, base64url.  |
| `keys.auth`   | The browser's auth secret from the subscription, base64url. |

## Outputs

### 204 No Content

Saved. No body.

When a reminder is due, each saved browser receives an encrypted push whose payload is:

```json
{
  "note_id": "33333333-3333-4333-8333-333333333333",
  "fire_at": "2025-03-01T09:00:00Z",
  "title": "Call mum"
}
```

### 400 Bad Request

A field is missing or not valid, or `device_id` is not one of this user's devices.

Header: `Content-Type: application/problem+json`

```json
{
  "type": "about:blank",
  "title": "Bad Request",
  "status": 400,
  "detail": "The push address is not valid.",
  "code": "validation_failed"
}
```

Other `detail` values: `"Device is required."`, `"The subscription keys are missing."`, `"The subscription keys are not valid."`, `"This device is not registered."`, `"The request is not valid."` (the body is not JSON).

### 401 Unauthorized

The access token is missing, invalid or expired (`unauthorized`), or the account is deleted (`account_deleted`).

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

For a deleted account the body has `"detail": "This account was deleted. Please log out."` and `"code": "account_deleted"`.

### 503 Service Unavailable

The server has no VAPID keys, so it sends no backup pushes. Nothing is saved.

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

### 415 Unsupported Media Type

The `Content-Type` header is missing or is not `application/json`. This body has no `code`.

```json
{
  "type": "about:blank",
  "title": "Unsupported Media Type",
  "status": 415,
  "detail": "The request is not valid."
}
```
