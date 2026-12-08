import { describe, expect, it } from "vitest";
import {
  arrive,
  descendsFrom,
  editedAfterTrash,
  isConflict,
  openConflict,
  parentsOf,
  pointerAfterConflict,
  pointerAfterNoteRow,
  pointerAfterPick,
} from "./conflicts";
import type { Conflict } from "./types";

// v1 is the first version. Laptop: v1 -> v2 -> v4. Phone: v1 -> v3 -> v5. Tablet: v1 -> v6.
const parentOf = parentsOf([
  { id: "v1", parentVersionId: null },
  { id: "v2", parentVersionId: "v1" },
  { id: "v3", parentVersionId: "v1" },
  { id: "v4", parentVersionId: "v2" },
  { id: "v5", parentVersionId: "v3" },
  { id: "v6", parentVersionId: "v1" },
]);

function conflict(over: Partial<Conflict> = {}): Conflict {
  return {
    id: "c1",
    noteId: "n1",
    mergedVersionId: "v2",
    conflictingVersionId: "v3",
    detectedAt: "2025-03-03T11:00:01Z",
    resolvedAt: null,
    chosenVersionId: null,
    ...over,
  };
}

const base = { openConflictOnParent: false, parentOf };

describe("detection", () => {
  it("an edit of the current version moves the pointer", () => {
    expect(
      arrive({
        ...base,
        versionId: "v2",
        parentVersionId: "v1",
        currentVersionId: "v1",
      }),
    ).toBe("fast-forward");
    expect(
      isConflict({
        ...base,
        versionId: "v2",
        parentVersionId: "v1",
        currentVersionId: "v1",
      }),
    ).toBe(false);
  });

  it("a version whose parent is no longer current is a conflict", () => {
    expect(
      isConflict({
        ...base,
        versionId: "v3",
        parentVersionId: "v1",
        currentVersionId: "v2",
      }),
    ).toBe(true);
  });

  it("a third device on the same parent is another conflict", () => {
    expect(
      arrive({
        ...base,
        versionId: "v6",
        parentVersionId: "v1",
        currentVersionId: "v2",
      }),
    ).toBe("conflict");
  });

  it("more edits on the badged side move the badge", () => {
    expect(
      arrive({
        ...base,
        versionId: "v5",
        parentVersionId: "v3",
        currentVersionId: "v2",
        openConflictOnParent: true,
      }),
    ).toBe("extends-conflict");
  });

  it("a version the pointer already passed is not a conflict", () => {
    expect(
      arrive({
        ...base,
        versionId: "v2",
        parentVersionId: "v1",
        currentVersionId: "v4",
      }),
    ).toBe("already-current");
  });

  it("a first version is never a conflict", () => {
    expect(
      arrive({
        ...base,
        versionId: "v1",
        parentVersionId: null,
        currentVersionId: null,
      }),
    ).toBe("fast-forward");
  });

  it("a loop in the tree ends", () => {
    const loop = parentsOf([
      { id: "a", parentVersionId: "b" },
      { id: "b", parentVersionId: "a" },
    ]);
    expect(descendsFrom("a", "v1", loop)).toBe(false);
  });
});

describe("pointer", () => {
  it("a note row only moves forward, so a pin with an older pointer keeps the newer text", () => {
    expect(pointerAfterNoteRow("v2", "v1", parentOf)).toBe("v2");
    expect(pointerAfterNoteRow("v1", "v2", parentOf)).toBe("v2");
    expect(pointerAfterNoteRow("v3", "v2", parentOf)).toBe("v2");
  });

  it("while a conflict is open the merged edit is current on every device", () => {
    // The phone was showing its own edit.
    expect(pointerAfterConflict(conflict(), "v3", parentOf)).toBe("v2");
    // The laptop kept editing after the merge.
    expect(pointerAfterConflict(conflict(), "v4", parentOf)).toBe("v4");
  });

  it("a pick moves the pointer, and the later pick wins when picks are applied in receive order", () => {
    const first = conflict({
      resolvedAt: "2025-03-03T12:00:00Z",
      chosenVersionId: "v3",
    });
    const later = conflict({
      resolvedAt: "2025-03-03T11:00:00Z",
      chosenVersionId: "v2",
    });
    let current: string = "v2";
    current = pointerAfterConflict(first, current, parentOf);
    expect(current).toBe("v3");
    current = pointerAfterConflict(later, current, parentOf);
    expect(current).toBe("v2");
  });

  it("picking the merged side keeps an edit made after it", () => {
    expect(pointerAfterPick("v2", "v4", parentOf)).toBe("v4");
  });
});

describe("badge", () => {
  it("shows the newest open conflict and ignores resolved ones", () => {
    expect(openConflict([])).toBeNull();
    expect(
      openConflict([conflict({ resolvedAt: "x", chosenVersionId: "v2" })]),
    ).toBeNull();
    const newer = conflict({ id: "c2", detectedAt: "2025-03-04T00:00:00Z" });
    expect(openConflict([conflict(), newer])?.id).toBe("c2");
  });
});

describe("edit after trash", () => {
  const trashed = {
    trashedAt: "2025-03-03T10:00:00Z",
    serverUpdatedAt: "2025-03-03T10:00:01Z",
  };

  it("is true when the current version reached the server after the trash did", () => {
    expect(
      editedAfterTrash(trashed, { receivedAt: "2025-03-03T11:00:00Z" }),
    ).toBe(true);
  });

  it("is false for a version from before the trash, a note out of the trash, or one not yet synced", () => {
    expect(
      editedAfterTrash(trashed, { receivedAt: "2025-03-03T09:00:00Z" }),
    ).toBe(false);
    expect(
      editedAfterTrash(
        { ...trashed, trashedAt: null },
        { receivedAt: "2025-03-03T11:00:00Z" },
      ),
    ).toBe(false);
    expect(editedAfterTrash(trashed, { receivedAt: null })).toBe(false);
    expect(
      editedAfterTrash(
        { ...trashed, serverUpdatedAt: null },
        { receivedAt: "2025-03-03T11:00:00Z" },
      ),
    ).toBe(false);
  });
});
