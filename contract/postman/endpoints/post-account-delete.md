# POST /account/delete
Deletes the signed-in account. The password is asked again. The row in `users` stays with `deleted_at` set, and every refresh token is revoked. Other devices are logged out the next time they refresh or sync. Nobody can log in to the account afterwards.
```
POST http://localhost:8080/account/delete
```
## Headers
| Header          | Value                   |
| --------------- | ----------------------- |
| `Content-Type`  | `application/json`      |
| `Authorization` | `Bearer <access-token>` |
Edit before sending: the `access_token` from the last register, login or refresh response.
## Input body
Paste this into Postman under Body > raw > JSON.
```json
{
  "password": "correct-horse-battery"
}
```
Edit before sending:
| Field      | What to change                  |
| ---------- | ------------------------------- |
| `password` | The account's current password. |
## Outputs
### 204 No Content
Account marked deleted. No body. The refresh cookie is cleared:
```
Set-Cookie: refresh_token=; Path=/auth; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Secure; HttpOnly; SameSite=Strict
```
An access token already issued still passes its signature check until `expires_in` runs out, but a second delete answers 401 `account_deleted`.
### 400 Bad Request
`password` is missing or blank, or the body is not JSON.
Header: `Content-Type: application/problem+json`
```json
{
  "type": "about:blank",
  "title": "Bad Request",
  "status": 400,
  "detail": "Enter your password.",
  "code": "validation_failed"
}
```
### 401 Unauthorized
The access token is missing, invalid or expired (`unauthorized`), or the account is already deleted (`account_deleted`).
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
For an already deleted account the body has `"detail": "This account was deleted. Please log out."` and `"code": "account_deleted"`.
### 403 Forbidden
The password is wrong. Nothing changes.
Header: `Content-Type: application/problem+json`
```json
{
  "type": "about:blank",
  "title": "Forbidden",
  "status": 403,
  "detail": "The password is wrong.",
  "code": "wrong_password"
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
