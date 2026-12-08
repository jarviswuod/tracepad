import { describe, expect, it } from "vitest";
import { loadExchanges, outboxFromWire } from "../test/syncFixtures";
import { fromWireChange, toWireRow } from "./wire";

describe("push rows match the contract fixtures", () => {
  const pushed = ["push", "conflict"]
    .flatMap((file) => loadExchanges(file as "push" | "conflict"))
    .filter((item) => item.operation === "pushSync");
  for (const item of pushed) {
    it(`${item.name}: every outbox row becomes the fixture's wire row`, () => {
      for (const row of item.request.body!.rows) {
        expect(toWireRow(outboxFromWire(row))).toEqual(row);
      }
    });
  }

  it("leaves out device-only columns", () => {
    const wire = toWireRow({
      id: "r1",
      userId: "u1",
      entityType: "note",
      entityId: "n1",
      op: "update",
      payload: {
        id: "n1",
        userId: "u1",
        currentVersionId: "v1",
        isPinned: true,
        isArchived: false,
        color: null,
        trashedAt: null,
        sortPosition: 3,
        createdAt: "2025-03-01T08:00:00Z",
        updatedAt: "2025-03-01T08:00:00Z",
        serverUpdatedAt: null,
      },
      createdAt: "2025-03-01T08:00:00Z",
      status: "pending",
      attempts: 0,
      lastError: null,
    });
    expect(Object.keys(wire.payload).sort()).toEqual([
      "color",
      "created_at",
      "current_version_id",
      "id",
      "is_archived",
      "is_pinned",
      "trashed_at",
      "updated_at",
    ]);
  });

  it("sends an empty payload for a delete or a purge", () => {
    const wire = toWireRow({
      id: "r1",
      userId: null,
      entityType: "label",
      entityId: "l1",
      op: "delete",
      payload: { id: "l1" },
      createdAt: "2025-03-01T08:00:00Z",
      status: "pending",
      attempts: 0,
      lastError: null,
    });
    expect(wire.payload).toEqual({});
  });
});

describe("pulled rows from the contract fixtures", () => {
  const pages = loadExchanges("pull").filter((item) => item.status === 200);
  const changes = pages.flatMap(
    (item) => item.response.body.changes as unknown[],
  );

  it("every fixture row is understood", () => {
    expect(changes.length).toBeGreaterThan(0);
    for (const change of changes) expect(fromWireChange(change)).not.toBeNull();
  });

  it("names fields the way the device does", () => {
    const version = fromWireChange(changes[0]);
    expect(version).toMatchObject({
      seq: 1,
      entityType: "version",
      noteId: "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
      receivedAt: "2025-03-01T08:05:00Z",
      record: {
        noteId: "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
        parentVersionId: null,
        body: "Milk\nEggs",
      },
    });
  });

  it("reads a purge with no payload", () => {
    const purge = changes
      .map(fromWireChange)
      .find((change) => change?.op === "purge");
    expect(purge).toMatchObject({
      entityType: "note",
      noteId: expect.any(String),
      record: null,
    });
  });

  it("reads another device's draft with that device's name", () => {
    const base = {
      seq: 40,
      row_id: "eeeeeeee-eeee-4eee-8eee-000000000050",
      device_id: "11111111-1111-4111-8111-111111111111",
      device_name: "Laptop",
      entity_type: "draft",
      entity_id: "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
      client_at: "2025-03-01T08:06:00Z",
      received_at: "2025-03-01T08:06:01Z",
    };
    expect(
      fromWireChange({
        ...base,
        op: "update",
        payload: {
          note_id: base.entity_id,
          device_id: base.device_id,
          base_version_id: null,
          kind: "text",
          title: "Groceries",
          body: "Milk",
          checklist_items: null,
          updated_at: "2025-03-01T08:06:00Z",
        },
      }),
    ).toMatchObject({
      entityType: "draft",
      noteId: base.entity_id,
      deviceId: base.device_id,
      deviceName: "Laptop",
      record: {
        noteId: base.entity_id,
        deviceId: base.device_id,
        body: "Milk",
        updatedAt: "2025-03-01T08:06:00Z",
      },
    });
    // A delete names the note in entity_id and the device that typed the draft in device_id.
    expect(fromWireChange({ ...base, op: "delete", payload: {} })).toMatchObject({
      entityType: "draft",
      op: "delete",
      noteId: base.entity_id,
      deviceId: base.device_id,
      record: null,
    });
    expect(
      fromWireChange({ ...base, op: "update", payload: { note_id: base.entity_id } }),
    ).toBeNull();
  });

  it("skips a row that does not follow the contract", () => {
    expect(fromWireChange(null)).toBeNull();
    expect(
      fromWireChange({
        seq: 1,
        entity_type: "nope",
        entity_id: "x",
        op: "create",
        received_at: "x",
      }),
    ).toBeNull();
    expect(
      fromWireChange({
        seq: 1,
        entity_type: "label",
        entity_id: "x",
        op: "create",
        payload: {},
        received_at: "x",
      }),
    ).toBeNull();
  });
});
