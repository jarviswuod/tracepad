# POST /auth/refresh

Swaps the refresh token for a new access token and a new refresh token. The old refresh token stops working.

```
POST http://localhost:8080/auth/refresh
```

## Headers

| Header   | Value                           |
| -------- | ------------------------------- |
| `Cookie` | `refresh_token=<refresh-token>` |

Postman's cookie jar may send the cookie for you after register or login. If this call returns 401, add the `Cookie` header by hand with the value from the `Set-Cookie` of the last register, login or refresh response.

## Input body

None. Leave the body empty.

Edit before sending: the `refresh_token` value in the `Cookie` header. Each value works once, so use the one from the most recent response.

## Outputs

### 200 OK

Headers:

```
Content-Type: application/json
Cache-Control: no-store
Set-Cookie: refresh_token=<new-refresh-token>; Path=/auth; Max-Age=2592000; Expires=<date 30 days ahead>; Secure; HttpOnly; SameSite=Strict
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

### 401 Unauthorized

The cookie is missing, the token is unknown, expired or already used, or the account was deleted.

Header: `Content-Type: application/problem+json`

```json
{
  "type": "about:blank",
  "title": "Unauthorized",
  "status": 401,
  "detail": "Please log in again.",
  "code": "invalid_token"
}
```
