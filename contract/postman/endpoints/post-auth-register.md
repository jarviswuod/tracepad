# POST /auth/register

Creates an account and signs in this device. The access token comes back in the body. The refresh token comes back as an httpOnly cookie.

```
POST http://localhost:8080/auth/register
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

| Field         | What to change                                                                                           |
| ------------- | -------------------------------------------------------------------------------------------------------- |
| `email`       | Any address not registered yet. Stored lower-case. Spaces around it are removed.                         |
| `password`    | 8 characters or more, at most 72 bytes. A password of only spaces is rejected.                            |
| `device_id`   | A new UUID for each fake device. A device that already belongs to another account is rejected (see 400). |
| `device_name` | Any text up to 100 characters.                                                                           |
| `platform`    | `web` or `android`.                                                                                      |

## Outputs

### 201 Created

The account exists and this device is signed in.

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

`access_token`, `user.id` and the cookie value differ on every call. `expires_in` is in seconds.

### 400 Bad Request

A field is missing or invalid, the body is not JSON, or the device belongs to another account. The server returns one problem only. When several fields are wrong, it reports the one whose field name comes first alphabetically (`deviceId`, `deviceName`, `email`, `password`, `platform`).

Header: `Content-Type: application/problem+json`

```json
{
  "type": "about:blank",
  "title": "Bad Request",
  "status": 400,
  "detail": "Password must be at least 8 characters.",
  "code": "validation_failed"
}
```

Possible `detail` values:

| `detail`                                          | Cause                                                                                       |
| ------------------------------------------------- | ------------------------------------------------------------------------------------------- |
| `Enter an email address.`                         | `email` missing or blank                                                                    |
| `That email is too long.`                         | `email` over 254 characters                                                                 |
| `Enter a valid email address.`                    | `email` is not in the form `name@host.tld`                                                  |
| `Enter a password.`                               | `password` missing, or only spaces                                                          |
| `Password must be at least 8 characters.`         | `password` under 8 characters                                                               |
| `Password must be at most 72 bytes.`              | `password` over 72 bytes                                                                    |
| `Device id is required.`                          | `device_id` missing                                                                         |
| `Device name is required.`                        | `device_name` missing or blank                                                              |
| `Device name is too long.`                        | `device_name` over 100 characters                                                           |
| `Platform is required.`                           | `platform` missing                                                                          |
| `Platform must be web or android.`                | `platform` is something else                                                                |
| `This device is already used by another account.` | `device_id` belongs to a different account                                                  |
| `The request is not valid.`                       | The body is not JSON, or a field has the wrong type (for example `device_id` is not a UUID) |

### 409 Conflict

The email already has an account. Send the same fields to `/auth/login` instead.

Header: `Content-Type: application/problem+json`

```json
{
  "type": "about:blank",
  "title": "Conflict",
  "status": 409,
  "detail": "That email already has an account.",
  "code": "email_in_use"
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
