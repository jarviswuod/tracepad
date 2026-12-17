import { useEffect, useState } from "react";
import {
  getOpenConflict,
  pickConflictVersion,
  type ConflictCompare,
} from "../../data/conflicts";
import type { TracepadDatabase } from "../../data/db";
import { listLabels } from "../../data/labels";
import { ensureDeviceId } from "../../data/notes";
import type { Label, NoteVersion, Uuid } from "../../domain/types";
import { BoardShell } from "../board/Board";
import {
  compareVersions,
  versionText,
  type DiffPiece,
} from "../history/compare";
import "../history/history.css";
import "./conflicts.css";

type Loaded = {
  labels: Label[];
  deviceId: Uuid;
  compare: ConflictCompare | null;
};

/**
 * The conflict compare screen. Outgoing is the merged edit, current now, with the words it would
 * lose in red. Incoming is the later edit, with the words it would bring in green. Picking one makes
 * it current on every device; the other stays in history. "Decide later" changes nothing.
 */
export function ConflictPage({
  db,
  noteId,
  onDone,
}: {
  db: TracepadDatabase;
  noteId: Uuid;
  /** Back to the board, after a pick or "Decide later". */
  onDone: () => void;
}) {
  const [loaded, setLoaded] = useState<Loaded | null>(null);
  const [failed, setFailed] = useState(false);
  const [picking, setPicking] = useState(false);

  useEffect(() => {
    let active = true;
    void Promise.all([
      listLabels(db),
      ensureDeviceId(db),
      getOpenConflict(db, noteId),
    ])
      .then(([labels, deviceId, compare]) => {
        if (active) setLoaded({ labels, deviceId, compare });
      })
      .catch(() => {
        if (active) setFailed(true);
      });
    return () => {
      active = false;
    };
  }, [db, noteId]);

  const later = (
    <button type="button" className="conflict-later" onClick={onDone}>
      Decide later
    </button>
  );

  if (failed || loaded == null || loaded.compare == null) {
    return (
      <BoardShell labels={loaded?.labels ?? []}>
        <div className="history conflict">
          <p>
            {failed
              ? "Couldn't load the conflict"
              : loaded
                ? "No conflict to compare"
                : "Loading conflict"}
          </p>
          {failed || loaded ? (
            <button type="button" onClick={onDone}>
              Back to notes
            </button>
          ) : null}
        </div>
      </BoardShell>
    );
  }

  const { conflict, merged, conflicting } = loaded.compare;
  const diff = compareVersions(versionText(merged), versionText(conflicting));
  const deviceId = loaded.deviceId;

  async function pick(version: NoteVersion) {
    if (picking) return;
    setPicking(true);
    try {
      await pickConflictVersion(db, {
        conflictId: conflict.id,
        chosenVersionId: version.id,
        deviceId,
      });
      onDone();
    } finally {
      setPicking(false);
    }
  }

  return (
    <BoardShell labels={loaded.labels}>
      <div className="history conflict">
        <h2>Compare versions</h2>
        <p className="conflict-hint">
          This note was edited on two devices while offline. The first edit to
          sync is shown now. Pick the one to keep. The other stays in history.
        </p>
        <div className="compare-sides">
          <section
            aria-label="Outgoing version"
            className="compare-pane conflict-outgoing"
          >
            <h3>Outgoing (shown now)</h3>
            <p className="compare-title">
              <DiffPieces pieces={diff.title.older} />
            </p>
            <p className="compare-body">
              <DiffPieces pieces={diff.body.older} />
            </p>
            <button
              type="button"
              className="conflict-pick"
              disabled={picking}
              onClick={() => void pick(merged)}
            >
              Keep outgoing
            </button>
          </section>
          <section
            aria-label="Incoming version"
            className="compare-pane conflict-incoming"
          >
            <h3>Incoming</h3>
            <p className="compare-title">
              <DiffPieces pieces={diff.title.newer} />
            </p>
            <p className="compare-body">
              <DiffPieces pieces={diff.body.newer} />
            </p>
            <button
              type="button"
              className="conflict-pick"
              disabled={picking}
              onClick={() => void pick(conflicting)}
            >
              Keep incoming
            </button>
          </section>
        </div>
        {later}
      </div>
    </BoardShell>
  );
}

function DiffPieces({ pieces }: { pieces: DiffPiece[] }) {
  return pieces.map((piece, index) =>
    piece.mark === "same" ? (
      <span key={index}>{piece.text}</span>
    ) : (
      <span
        key={index}
        className={piece.mark === "added" ? "diff-added" : "diff-removed"}
      >
        {piece.text}
      </span>
    ),
  );
}
