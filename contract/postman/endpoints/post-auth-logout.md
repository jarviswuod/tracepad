# POST /auth/logout

Signs this device out. The refresh token is revoked and the cookie is cleared. Repeating the call, or calling it with no cookie, gives the same answer.

```
POST http://localhost:8080/auth/logout
```

## Headers

| Header   | Value                           |
| -------- | ------------------------------- |
| `Cookie` | `refresh_token=<refresh-token>` |

Postman's cookie jar may send the cookie for you after register or login. If the token is not revoked, add the `Cookie` header by hand with the value from the `Set-Cookie` of the last register, login or refresh response.

## Input body

None. Leave the body empty.

Edit before sending: the `refresh_token` value in the `Cookie` header.

## Outputs

### 204 No Content

No body. The cookie is cleared:

```
Set-Cookie: refresh_token=; Path=/auth; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Secure; HttpOnly; SameSite=Strict
```

An access token already issued keeps working until its `expires_in` runs out.
