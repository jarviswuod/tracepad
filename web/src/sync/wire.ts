import type { PulledChange } from "../data/sync";
import type { EntityType, OutboxRow, Uuid } from "../domain/types";

/** The device keeps camelCase names. The contract uses the schema's snake_case. */
function snake(key: string): string {
  return key.replace(/[A-Z]/g, (letter) => `_${letter.toLowerCase()}`);
}
function camel(key: string): string {
  return key.replace(/_([a-z])/g, (_, letter: string) => letter.toUpperCase());
}
function renameKeys(value: unknown, rename: (key: string) => string): unknown {
  if (Array.isArray(value))
    return value.map((item) => renameKeys(item, rename));
  if (value == null || typeof value !== "object") return value;
  const out: Record<string, unknown> = {};
  for (const [key, inner] of Object.entries(value))
    out[rename(key)] = renameKeys(inner, rename);
  return out;
}

/** The columns each payload carries in contract/openapi.yaml. Device-only columns are left out. */
/** Device field names for a contract payload. */
export function camelKeys(value: unknown): unknown {
  return renameKeys(value, camel);
}

const WIRE_FIELDS: Record<EntityType, readonly string[]> = {
  note: [
    "id",
    "current_version_id",
    "is_pinned",
    "is_archived",
    "color",
    "trashed_at",
    "created_at",
    "updated_at",
  ],
  version: [
    "id",
    "note_id",
    "parent_version_id",
    "device_id",
    "kind",
    "title",
    "body",
    "checklist_items",
    "created_at",
  ],
  draft: [
    "note_id",
    "device_id",
    "base_version_id",
    "kind",
    "title",
    "body",
    "checklist_items",
    "updated_at",
  ],
  tick: ["note_id", "item_id", "ticked", "updated_at"],
  conflict: [
    "id",
    "note_id",
    "merged_version_id",
    "conflicting_version_id",
    "detected_at",
    "resolved_at",
    "chosen_version_id",
  ],
  history: ["id", "note_id", "device_id", "type", "payload", "occurred_at"],
  label: ["id", "name", "updated_at"],
  note_label: ["note_id", "label_id", "is_removed", "updated_at"],
  reminder: [
    "note_id",
    "fire_at",
    "repeat_interval",
    "last_fired_at",
    "dismissed_at",
    "updated_at",
  ],
};

export type WireRow = {
  id: Uuid;
  entity_type: EntityType;
  entity_id: Uuid;
  op: OutboxRow["op"];
  payload: Record<string, unknown>;
  client_at: string;
};

/** One outbox row as a /sync/push row. A delete or purge sends an empty payload. */
export function toWireRow(row: OutboxRow): WireRow {
  let payload: Record<string, unknown> = {};
  if (row.op === "create" || row.op === "update") {
    const all = renameKeys(row.payload, snake) as Record<string, unknown>;
    for (const field of WIRE_FIELDS[row.entityType])
      payload[field] = all[field] ?? null;
  }
  return {
    id: row.id,
    entity_type: row.entityType,
    entity_id: row.entityId,
    op: row.op,
    payload,
    client_at: row.createdAt,
  };
}

const REQUIRED: Partial<Record<EntityType, readonly string[]>> = {
  note: ["id", "updated_at"],
  version: ["id", "note_id"],
  draft: ["note_id", "device_id", "updated_at"],
  tick: ["note_id", "item_id"],
  conflict: ["id", "note_id"],
  history: ["id", "note_id"],
  label: ["id", "updated_at"],
  note_label: ["note_id", "label_id", "updated_at"],
  reminder: ["note_id", "fire_at", "updated_at"],
};

const ENTITY_TYPES = new Set<string>(Object.keys(WIRE_FIELDS));
const OPS = new Set<string>(["create", "update", "delete", "purge"]);

function isRecord(value: unknown): value is Record<string, unknown> {
  return value != null && typeof value === "object" && !Array.isArray(value);
}

/**
 * One change_log row from /sync/pull as a device change. A row that does not look like the contract
 * returns null. The caller skips it so one bad row cannot block the bookmark.
 */
export function fromWireChange(wire: unknown): PulledChange | null {
  if (!isRecord(wire)) return null;
  const {
    seq,
    entity_type: entityType,
    entity_id: entityId,
    op,
    payload,
    received_at: receivedAt,
    device_id: deviceId,
    device_name: deviceName,
  } = wire;
  if (
    typeof seq !== "number" ||
    typeof entityId !== "string" ||
    typeof receivedAt !== "string"
  )
    return null;
  if (typeof entityType !== "string" || !ENTITY_TYPES.has(entityType))
    return null;
  if (typeof op !== "string" || !OPS.has(op)) return null;
  const type = entityType as EntityType;
  const base = {
    seq,
    entityId,
    receivedAt,
    deviceId: typeof deviceId === "string" ? deviceId : null,
    deviceName: typeof deviceName === "string" ? deviceName : null,
  };
  if (op === "delete" || op === "purge") {
    // A draft delete removes the pushing device's draft of the note in entity_id.
    const noteId =
      type === "note" || type === "reminder" || type === "draft"
        ? entityId
        : null;
    return { ...base, noteId, op, entityType: type, record: null };
  }
  if (!isRecord(payload)) return null;
  for (const field of REQUIRED[type] ?? [])
    if (typeof payload[field] !== "string") return null;
  const renamed = renameKeys(payload, camel) as Record<string, unknown>;
  const record: Record<string, unknown> = {};
  for (const field of WIRE_FIELDS[type])
    record[camel(field)] = renamed[camel(field)] ?? null;
  const noteId =
    type === "note"
      ? (record.id as string)
      : type === "label"
        ? null
        : (record.noteId as string);
  return { ...base, noteId, op, entityType: type, record } as PulledChange;
}
