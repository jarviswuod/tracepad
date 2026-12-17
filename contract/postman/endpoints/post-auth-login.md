# POST /auth/login

Signs in an existing account on this device. The access token comes back in the body. The refresh token comes back as an httpOnly cookie.

```
POST http://localhost:8080/auth/login
```

## Headers

| Header         | Value              |
| -------------- | ------------------ |
| `Content-Type` | `application/json` |

No `Authorization` header. This endpoint is public.

## Input body

Paste this into Postman under Body > raw > JSON.

```json
{
  "email": "ada@example.com",
  "password": "correct-horse-battery",
  "device_id": "b7e1c0a4-3d52-4f8e-a6c9-1d2e3f4a5b6c",
  "device_name": "Postman",
  "platform": "web"
}
```

Edit before sending:

| Field         | What to change                                                                                                                     |
| ------------- | ---------------------------------------------------------------------------------------------------------------------------------- |
| `email`       | The email you registered. Case and surrounding spaces don't matter.                                                                |
| `password`    | The password you registered with. Over 72 bytes is rejected (400). A wrong one returns 401.                                     |
| `device_id`   | A UUID. Reuse the one from register to sign in on the same device. A device that belongs to another account is rejected (see 400). |
| `device_name` | Any text up to 100 characters.                                                                                                     |
| `platform`    | `web` or `android`.                                                                                                                |

## Outputs

### 200 OK

Signed in.

Headers:

```
Content-Type: application/json
Cache-Control: no-store
Set-Cookie: refresh_token=<refresh-token>; Path=/auth; Max-Age=2592000; Expires=<date 30 days ahead>; Secure; HttpOnly; SameSite=Strict
```

Body:

```json
{
  "access_token": "<access-token>",
  "expires_in": 900,
  "user": {
    "id": "3f2b8c1e-5a4d-4e7a-9b61-0c2d8e4f7a10",
    "email": "ada@example.com"
  }
}
```

`access_token`, `user.id` and the cookie value differ per account and per call. `expires_in` is in seconds.

Signing in again on the same `device_id` revokes that device's previous refresh token. The new cookie is the only one that still works.

### 400 Bad Request

A field is missing or invalid, the body is not JSON, or the device belongs to another account. The server returns one problem only. When several fields are wrong, it reports the one whose field name comes first alphabetically (`deviceId`, `deviceName`, `email`, `password`, `platform`).

Header: `Content-Type: application/problem+json`

```json
{
  "type": "about:blank",
  "title": "Bad Request",
  "status": 400,
  "detail": "Enter a password.",
  "code": "validation_failed"
}
```

Possible `detail` values:

| `detail`                                          | Cause                                                                                       |
| ------------------------------------------------- | ------------------------------------------------------------------------------------------- |
| `Enter an email address.`                         | `email` missing or blank                                                                    |
| `That email is too long.`                         | `email` over 254 characters                                                                 |
| `Enter a password.`                               | `password` missing or blank                                                                 |
| `Password must be at most 72 bytes.`              | `password` is longer than 72 bytes                                                          |
| `Device id is required.`                          | `device_id` missing                                                                         |
| `Device name is required.`                        | `device_name` missing or blank                                                              |
| `Device name is too long.`                        | `device_name` over 100 characters                                                           |
| `Platform is required.`                           | `platform` missing                                                                          |
| `Platform must be web or android.`                | `platform` is something else                                                                |
| `This device is already used by another account.` | `device_id` belongs to a different account                                                  |
| `The request is not valid.`                       | The body is not JSON, or a field has the wrong type (for example `device_id` is not a UUID) |

### 401 Unauthorized

The email is unknown, the account was deleted, or the password is wrong. The message does not say which.

Header: `Content-Type: application/problem+json`

```json
{
  "type": "about:blank",
  "title": "Unauthorized",
  "status": 401,
  "detail": "Email or password is wrong.",
  "code": "invalid_credentials"
}
```

### 415 Unsupported Media Type

The `Content-Type` header is missing or is not `application/json`. This body has no `code`.

Header: `Content-Type: application/problem+json`

```json
{
  "type": "about:blank",
  "title": "Unsupported Media Type",
  "status": 415,
  "detail": "The request is not valid."
}
```

### 429 Too Many Requests

The email had 5 wrong passwords. It stays locked for 5 minutes, even if the next password is right. A server restart clears the lock.

Headers:

```
Content-Type: application/problem+json
Retry-After: 300
```

`Retry-After` is the number of seconds left, so it counts down from about 300.

```json
{
  "type": "about:blank",
  "title": "Too Many Requests",
  "status": 429,
  "detail": "Too many tries. Try again in a few minutes.",
  "code": "too_many_attempts"
}
```
