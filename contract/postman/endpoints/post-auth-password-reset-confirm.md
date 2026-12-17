# POST /auth/password-reset/confirm
Sets a new password with the token from the emailed link. The token works once. A reset revokes every refresh token of the account, so every device is logged out.
```
POST http://localhost:8080/auth/password-reset/confirm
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
  "token": "<token-from-the-email-link>",
  "new_password": "a-new-correct-horse"
}
```
Edit before sending:
| Field          | What to change                                                                             |
| -------------- | ------------------------------------------------------------------------------------------ |
| `token`        | The value after `token=` in the link in the email (open Mailpit at http://localhost:8025). |
| `new_password` | At least 8 characters and at most 72 bytes, not only spaces.                               |
## Outputs
### 204 No Content
Password changed. No body. Every refresh token of the account is revoked and the token is used up. Log in again with the new password.
### 400 Bad Request
A field is missing or invalid, or the body is not JSON. The link is not used up.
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
| `detail`                                  | Cause                                 |
| ----------------------------------------- | ------------------------------------- |
| `Enter a password.`                       | `new_password` missing or only spaces |
| `Password must be at least 8 characters.` | `new_password` is shorter than 8      |
| `Password must be at most 72 bytes.`      | `new_password` is longer than 72 bytes |
| `The reset link is not complete.`         | `token` missing or blank              |
| `The request is not valid.`               | The body is not JSON                  |
### 410 Gone
The token is unknown, expired (1 hour), already used, or its account was deleted.
Header: `Content-Type: application/problem+json`
```json
{
  "type": "about:blank",
  "title": "Gone",
  "status": 410,
  "detail": "This reset link has expired or was already used.",
  "code": "invalid_token"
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
