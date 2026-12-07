# POST /sync/push

Uploads up to 100 outbox rows from one device. Each row's `id` is its idempotency key. A row the server already has is not applied again and is answered as accepted with its first `seq`. A new row is written to its table and to the change log in the same transaction, and the server numbers it. A row that can't be applied is listed under `rejected` and stays pending on the device. Only the signed-in user's own data can be changed. `server_updated_at` and `received_at` come from the server clock, and the push that arrives later wins.

```
POST http://localhost:8080/sync/push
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
  "device_id": "11111111-1111-4111-8111-111111111111",
  "rows": [
    {
      "id": "eeeeeeee-eeee-4eee-8eee-000000000001",
      "entity_type": "label",
      "entity_id": "cccccccc-cccc-4ccc-8ccc-cccccccccccc",
      "op": "create",
      "payload": {
        "id": "cccccccc-cccc-4ccc-8ccc-cccccccccccc",
        "name": "Home",
        "updated_at": "2025-03-01T08:01:00Z"
      },
      "client_at": "2025-03-01T08:01:00Z"
    }
  ]
}
```

Edit before sending:
| Field | What to change |
| -------------------- | -------------------------------------------------------------------------------------------------------------------------------------- |
| `device_id` | The `device_id` you registered or logged in with. |
| `rows` | 1 to 100 outbox rows. The shape of `payload` depends on `entity_type`: see `contract/openapi.yaml` and `contract/fixtures/push.json`. |
| `rows[].id` | A new UUID for each row. Sending the same `id` again is safe. |
| `rows[].entity_type` | `note`, `version`, `tick`, `history`, `label`, `note_label` or `reminder`. `draft` and `conflict` are rejected for now. |
| `rows[].op` | `create` or `update`. `delete` for a `label` or `reminder`. `purge` for a `note` (delete forever). |

## Outputs

### 200 OK

Every row is answered once, in `accepted` or in `rejected`, even when some are rejected. `conflicts` is empty until conflict detection is built.

```json
{
  "accepted": [{ "id": "eeeeeeee-eeee-4eee-8eee-000000000001", "seq": 1 }],
  "rejected": [],
  "conflicts": []
}
```

A rejected row looks like this:

```json
{
  "accepted": [],
  "rejected": [
    {
      "id": "eeeeeeee-eeee-4eee-8eee-000000000009",
      "code": "validation_failed",
      "message": "label.name must not be empty"
    }
  ],
  "conflicts": []
}
```

### 400 Bad Request

The body is not valid JSON, `rows` is empty or has more than 100 rows, a row misses a field, `entity_type` or `op` is not one of the listed values, or `device_id` is not a device of this account. Nothing is stored.
Header: `Content-Type: application/problem+json`

```json
{
  "type": "about:blank",
  "title": "Bad Request",
  "status": 400,
  "detail": "Send between 1 and 100 rows.",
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
