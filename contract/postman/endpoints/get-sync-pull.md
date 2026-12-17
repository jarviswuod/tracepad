# GET /sync/pull
Downloads the signed-in user's `change_log` rows after the device's bookmark, oldest first, at most `limit` at a time. Rows for notes deleted forever come back as `op: "purge"` (the tombstone). Rows the device pushed itself come back too, and applying them again is harmless. The call also updates the device's `sync_state` row (`last_pulled_seq` and `last_pull_at`). The device saves the returned `bookmark` only after it has applied the rows. Each row carries `device_name`, the name of the device that pushed it, so another device can show "Laptop is editing" for a `draft` row. A `draft` `delete` removes that device's draft of the note `entity_id`.
```
GET http://localhost:8080/sync/pull?device_id=22222222-2222-4222-8222-222222222222&since=0&limit=200
```
## Headers
| Header          | Value                   |
| --------------- | ----------------------- |
| `Authorization` | `Bearer <access-token>` |
Edit before sending: the `access_token` from the last register, login or refresh response.
## Input body
None. The request uses query parameters.
| Parameter   | Required | What to change                                                                   |
| ----------- | -------- | -------------------------------------------------------------------------------- |
| `device_id` | yes      | The `device_id` you registered or logged in with.                                |
| `since`     | yes      | The bookmark from the last pull. `0` downloads everything. Must not be negative. |
| `limit`     | no       | Most rows to return, 1 to 500. Default 200.                                      |
## Outputs
### 200 OK
`has_more` is true when another page follows. Pull again with `since` set to `bookmark`. With no new rows, `changes` is empty and `bookmark` equals `since`.
```json
{
  "changes": [
    {
      "seq": 1,
      "row_id": "eeeeeeee-eeee-4eee-8eee-000000000001",
      "device_id": "11111111-1111-4111-8111-111111111111",
      "device_name": "Laptop",
      "entity_type": "label",
      "entity_id": "cccccccc-cccc-4ccc-8ccc-cccccccccccc",
      "op": "create",
      "payload": {
        "id": "cccccccc-cccc-4ccc-8ccc-cccccccccccc",
        "name": "Home",
        "updated_at": "2025-03-01T08:01:00Z"
      },
      "client_at": "2025-03-01T08:01:00Z",
      "received_at": "2025-03-01T08:05:02Z"
    }
  ],
  "bookmark": 1,
  "has_more": false
}
```
A note deleted forever comes back with `"op": "purge"` and an empty `payload`. The device removes the note.
### 400 Bad Request
`device_id` or `since` is missing or not valid, `since` is negative, `limit` is outside 1 to 500, or `device_id` is not a device of this account.
Header: `Content-Type: application/problem+json`
```json
{
  "type": "about:blank",
  "title": "Bad Request",
  "status": 400,
  "detail": "Ask for between 1 and 500 rows.",
  "code": "validation_failed"
}
```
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
### 410 Gone
`since` is above 0 and this device last pulled more than 60 days ago, so tombstones it needs may be gone. Nothing is changed. Download everything again with `since=0`. Pending outbox rows still upload.
Header: `Content-Type: application/problem+json`
```json
{
  "type": "about:blank",
  "title": "Gone",
  "status": 410,
  "detail": "The bookmark is too old. Download everything again.",
  "code": "bookmark_too_old"
}
```
