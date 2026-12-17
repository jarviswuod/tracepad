import type { Uuid } from "../domain/types";

/**
 * The note open in the editor. Sync never applies a pulled row for it, so the text
 * being typed is never replaced. The editor owns this value.
 */
let editorNoteId: Uuid | null = null;
const closedListeners = new Set<() => void>();

export function setEditorNote(noteId: Uuid | null): void {
  const closed = editorNoteId != null && noteId == null;
  editorNoteId = noteId;
  if (closed) for (const listener of [...closedListeners]) listener();
}

export function getEditorNote(): Uuid | null {
  return editorNoteId;
}

/** Rows held back for the open note are offered again when the editor closes. */
export function subscribeEditorClosed(listener: () => void): () => void {
  closedListeners.add(listener);
  return () => {
    closedListeners.delete(listener);
  };
}

const pulledListeners = new Set<() => void>();

/** The board re-reads the local database after a pull brought something in. */
export function subscribePulled(listener: () => void): () => void {
  pulledListeners.add(listener);
  return () => {
    pulledListeners.delete(listener);
  };
}

export function pulledChanges(): void {
  for (const listener of [...pulledListeners]) listener();
}
