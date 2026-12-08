# POST /sync/push

Uploads up to 100 outbox rows from one device. Each row's `id` is its idempotency key. A row the server already has is not applied again and is answered as accepted with its first `seq`. A new row is written to its table and to the change log in the same transaction, and the server numbers it. A row that can't be applied is listed under `rejected` and stays pending on the device. Only the signed-in user's own data can be changed. `server_updated_at` and `received_at` come from the server clock, and the push that arrives later wins.

Text works by parent links, in the order rows reach the server. A version whose parent is the note's current version becomes current. A version whose parent is no longer current is a conflict: the version that arrived first stays current, and the later one is listed under `conflicts` and logged as a `conflict` row for every device to pull. More versions built on the badged one move the same conflict to the newest (logged as an `update`). A `note` row only moves `current_version_id` forward, so a pin sent with an older version keeps the newer text. To pick a version, send the conflict back as `update` with `chosen_version_id` and `resolved_at` (see `contract/fixtures/conflict.json`). The later pick wins, and nothing is deleted.

Drafts sync per device. A `draft` row writes only the pushing device's draft of the note `entity_id`, so one device never replaces or removes another device's draft. For `create` or `update`, `payload.device_id` must be the request's `device_id`, and `base_version_id` (when set) must be a version of that note. A copy older than the stored draft (by `updated_at`) is accepted and changes nothing. A `delete` removes the pushing device's draft; send it when the draft has become a version. Its payload may be empty, and a draft that is already gone is fine.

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
| `rows[].entity_type` | `note`, `version`, `draft`, `tick`, `history`, `label`, `note_label`, `reminder` or `conflict` (a pick). |
| `rows[].op` | `create` or `update`. `delete` for a `label`, `reminder` or `draft`. `purge` for a `note` (delete forever). Only `update` for a `conflict`. |

## Outputs

### 200 OK

Every row is answered once, in `accepted` or in `rejected`, even when some are rejected. `conflicts` lists each conflict this push created or moved, and is empty otherwise.

```json
{
  "accepted": [{ "id": "eeeeeeee-eeee-4eee-8eee-000000000001", "seq": 1 }],
  "rejected": [],
  "conflicts": []
}
```

A version built on a version that is no longer current looks like this. The server makes `id` and `detected_at`:

```json
{
  "accepted": [{ "id": "eeeeeeee-eeee-4eee-8eee-000000000031", "seq": 12 }],
  "rejected": [],
  "conflicts": [
    {
      "id": "12121212-1212-4212-8212-121212121212",
      "note_id": "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
      "merged_version_id": "bbbbbbb2-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
      "conflicting_version_id": "bbbbbbb3-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
      "detected_at": "2025-03-03T11:00:01Z",
      "resolved_at": null,
      "chosen_version_id": null
    }
  ]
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

A draft row is the note's id in `entity_id` and this device's draft in `payload`:

```json
{
  "id": "eeeeeeee-eeee-4eee-8eee-000000000050",
  "entity_type": "draft",
  "entity_id": "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
  "op": "update",
  "payload": {
    "note_id": "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
    "device_id": "11111111-1111-4111-8111-111111111111",
    "base_version_id": "bbbbbbb1-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
    "kind": "text",
    "title": "Groceries",
    "body": "Milk\nEggs\nBread",
    "checklist_items": null,
    "updated_at": "2025-03-01T08:06:00Z"
  },
  "client_at": "2025-03-01T08:06:00Z"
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
