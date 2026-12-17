// Conflicts. The same rules as server/.../sync/ConflictRules.java.
// Order is server receive order, never a device clock: the edit that reaches the server first
// merges, and an edit that arrives later on a parent that is no longer current is the conflict.
// The server decides which edit conflicts. A device follows the rows it pulls, in seq order.
// Pin, labels, archive, ticks and reminders never conflict: the later change wins.
// Nothing is discarded. A pick only moves the note's current pointer.

import type { Conflict, NoteVersion, Uuid } from "./types";

/** The parent of a version, null for a first version, undefined when the version is not known. */
export type ParentOf = (versionId: Uuid) => Uuid | null | undefined;

export type Arrival =
  /** The parent is the current version, or a version after it: the pointer moves here. */
  | "fast-forward"
  /** The pointer is already at this version or past it. */
  | "already-current"
  /** Built on the badged version of an open conflict: the badge moves to this one. */
  | "extends-conflict"
  /** The parent is no longer the current version. */
  | "conflict";

/** A history longer than this is treated as not linked, so a bad loop cannot hang. */
const MAX_STEPS = 100_000;

/** True when `version` is `ancestor` or was built on it, however many edits later. */
export function descendsFrom(
  version: Uuid | null,
  ancestor: Uuid | null,
  parentOf: ParentOf,
): boolean {
  if (version == null || ancestor == null) return false;
  const seen = new Set<Uuid>();
  let at: Uuid | null | undefined = version;
  while (at != null && seen.size < MAX_STEPS && !seen.has(at)) {
    if (at === ancestor) return true;
    seen.add(at);
    at = parentOf(at);
  }
  return false;
}

/** What a new version does to the note it belongs to. */
export function arrive(input: {
  versionId: Uuid;
  parentVersionId: Uuid | null;
  currentVersionId: Uuid | null;
  /** True when the parent is the badged version of an open conflict on this note. */
  openConflictOnParent: boolean;
  parentOf: ParentOf;
}): Arrival {
  const { versionId, parentVersionId, currentVersionId, parentOf } = input;
  if (currentVersionId == null) return "fast-forward";
  if (parentVersionId == null) return "already-current";
  if (descendsFrom(currentVersionId, versionId, parentOf))
    return "already-current";
  if (descendsFrom(parentVersionId, currentVersionId, parentOf))
    return "fast-forward";
  return input.openConflictOnParent ? "extends-conflict" : "conflict";
}

/** A version whose parent is no longer the note's current version is a conflict. */
export function isConflict(input: Parameters<typeof arrive>[0]): boolean {
  const arrival = arrive(input);
  return arrival === "conflict" || arrival === "extends-conflict";
}

/** The pointer after a note row that names `incoming`. Only a move forward is taken. */
export function pointerAfterNoteRow(
  incoming: Uuid | null,
  current: Uuid | null,
  parentOf: ParentOf,
): Uuid | null {
  if (current == null || incoming == null) return current ?? incoming;
  return descendsFrom(incoming, current, parentOf) ? incoming : current;
}

/** The pointer after a pick. A note that already moved past the chosen version keeps the newer text. */
export function pointerAfterPick(
  chosen: Uuid,
  current: Uuid | null,
  parentOf: ParentOf,
): Uuid {
  return descendsFrom(current, chosen, parentOf) && current != null
    ? current
    : chosen;
}

/** While a conflict is open the merged edit is current, or an edit made after it. */
export function pointerWhileOpen(
  conflict: Conflict,
  current: Uuid | null,
  parentOf: ParentOf,
): Uuid {
  return descendsFrom(current, conflict.mergedVersionId, parentOf) &&
    current != null
    ? current
    : conflict.mergedVersionId;
}

/** Where a conflict row leaves the note's pointer. */
export function pointerAfterConflict(
  conflict: Conflict,
  current: Uuid | null,
  parentOf: ParentOf,
): Uuid {
  if (conflict.resolvedAt != null && conflict.chosenVersionId != null) {
    return pointerAfterPick(conflict.chosenVersionId, current, parentOf);
  }
  return pointerWhileOpen(conflict, current, parentOf);
}

/** The conflict the note's badge stands for: the newest one still open. Null when none is. */
export function openConflict(conflicts: readonly Conflict[]): Conflict | null {
  let found: Conflict | null = null;
  for (const conflict of conflicts) {
    if (conflict.resolvedAt != null) continue;
    if (found == null || conflict.detectedAt > found.detectedAt)
      found = conflict;
  }
  return found;
}

/** A lookup over versions the device holds. */
export function parentsOf(
  versions: readonly Pick<NoteVersion, "id" | "parentVersionId">[],
): ParentOf {
  const parents = new Map(
    versions.map((version) => [version.id, version.parentVersionId]),
  );
  return (versionId) =>
    parents.has(versionId) ? (parents.get(versionId) ?? null) : undefined;
}

/**
 * An edit that reached the server after the note was trashed. Both happen: the note stays in the trash
 * with the new version, and the trash card asks "Restore?". Both times are the server's, so a wrong
 * device clock can't change the answer.
 */
export function editedAfterTrash(
  note: { trashedAt: string | null; serverUpdatedAt: string | null },
  current: Pick<NoteVersion, "receivedAt">,
): boolean {
  if (
    note.trashedAt == null ||
    note.serverUpdatedAt == null ||
    current.receivedAt == null
  )
    return false;
  return Date.parse(current.receivedAt) > Date.parse(note.serverUpdatedAt);
}
