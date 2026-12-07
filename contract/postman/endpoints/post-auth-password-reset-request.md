# POST /auth/password-reset/request
Asks for a one-time password-reset link by email. The answer is always 202, whether or not the email has an account, so it can't be used to find accounts. When the account exists, an email with a link goes out. Locally, open Mailpit at http://localhost:8025.
```
POST http://localhost:8080/auth/password-reset/request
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
  "email": "ada@example.com"
}
```
Edit before sending:
| Field   | What to change                                                                                       |
| ------- | ---------------------------------------------------------------------------------------------------- |
| `email` | The email of the account. Case and surrounding spaces don't matter. Over 254 characters is rejected. |
## Outputs
### 202 Accepted
No body. If the email has an account, a message with the link `<web app>/reset-password?token=<token>` was sent. The link works once and expires after 1 hour. Using any link retires the account's other open links.
### 400 Bad Request
The email is missing, too long, not an email, or the body is not JSON.
Header: `Content-Type: application/problem+json`
```json
{
  "type": "about:blank",
  "title": "Bad Request",
  "status": 400,
  "detail": "Enter a valid email address.",
  "code": "validation_failed"
}
```
Possible `detail` values: `Enter an email address.`, `That email is too long.`, `Enter a valid email address.`, `The request is not valid.` (the body is not JSON).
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
