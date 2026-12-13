import { useEffect } from "react";
import {
  Navigate,
  Outlet,
  Route,
  Routes,
  useLocation,
  useNavigate,
  useParams,
} from "react-router-dom";
import type { TracepadDatabase } from "../data/db";
import type { Uuid } from "../domain/types";
import {
  BoardSettingsProvider,
  useBoardSettings,
  type BoardSettings,
} from "../features/board/boardSettings";
import { boardReturnPath } from "../features/board/viewPath";
import { DeleteAccountPage } from "../features/auth/DeleteAccountPage";
import { ForgotPasswordPage } from "../features/auth/ForgotPasswordPage";
import { LoginPage } from "../features/auth/LoginPage";
import { RegisterPage } from "../features/auth/RegisterPage";
import { ResetPasswordPage } from "../features/auth/ResetPasswordPage";
import { NotesHome } from "../features/editor/NotesHome";
import { ConflictPage } from "../features/conflicts/ConflictPage";
import { HistoryPage } from "../features/history/History";

type BoardLocationState = { openNoteId?: Uuid } | null;
type HistoryLocationState = {
  fromHistory?: boolean;
  boardPath?: string;
} | null;

/**
 * Notes at `/home`, the other views on their own paths, history at `/history/<note>/<version>`,
 * and a note's conflict compare screen at `/conflict/<note>`.
 */
export function AppRoutes({ db }: { db: TracepadDatabase }) {
  // The header's Sort and layout buttons share these. Outside the app shell, this provides its own.
  return (
    <BoardSettingsProvider>
      <RoutesWithSettings db={db} />
    </BoardSettingsProvider>
  );
}

function RoutesWithSettings({ db }: { db: TracepadDatabase }) {
  const settings = useBoardSettings()!;
  return (
    <Routes>
      <Route path="/" element={<Navigate to="/home" replace />} />
      <Route element={<BoardRoute db={db} settings={settings} />}>
        <Route path="/home" element={<Outlet />} />
        <Route path="/archive" element={<Outlet />} />
        <Route path="/trash" element={<Outlet />} />
        <Route path="/reminders" element={<Outlet />} />
        <Route path="/label/:name" element={<Outlet />} />
      </Route>
      <Route path="/login" element={<LoginPage />} />
      <Route path="/register" element={<RegisterPage />} />
      <Route path="/forgot-password" element={<ForgotPasswordPage />} />
      <Route path="/reset-password" element={<ResetPasswordPage />} />
      <Route path="/delete-account" element={<DeleteAccountPage />} />
      <Route path="/conflict/:noteId" element={<ConflictRoute db={db} />} />
      <Route
        path="/history/:noteId/:versionId?"
        element={<HistoryRoute db={db} settings={settings} />}
      />
    </Routes>
  );
}

function BoardRoute({
  db,
  settings,
}: {
  db: TracepadDatabase;
  settings: BoardSettings;
}) {
  const navigate = useNavigate();
  const location = useLocation();
  const openNoteId = (location.state as BoardLocationState)?.openNoteId ?? null;

  useEffect(() => {
    if (openNoteId == null) return;
    // A refresh keeps this history state, and the board's arrival ref starts over,
    // so the note would open again. Replace the entry once the id has been used.
    // The timer lets strict mode finish replaying the effect before the entry changes.
    const path = `${location.pathname}${location.search}${location.hash}`;
    const timer = window.setTimeout(() => {
      navigate(path, { replace: true, state: null });
    }, 0);
    return () => window.clearTimeout(timer);
  }, [openNoteId, location.pathname, location.search, location.hash, navigate]);

  return (
    <>
      <NotesHome
        db={db}
        sort={settings.sort}
        customBase={settings.customBase}
        layout={settings.layout}
        openNoteId={openNoteId}
        onSort={settings.onSort}
        onHistory={(noteId) =>
          navigate(`/history/${noteId}`, {
            state: { boardPath: location.pathname },
          })
        }
        onConflict={(noteId) =>
          navigate(`/conflict/${noteId}`, {
            state: { boardPath: location.pathname },
          })
        }
      />
      <Outlet />
    </>
  );
}

/** The compare screen for a note's open conflict. A pick or "Decide later" goes back to the board. */
function ConflictRoute({ db }: { db: TracepadDatabase }) {
  const navigate = useNavigate();
  const location = useLocation();
  const { noteId } = useParams();
  if (!noteId) return null;
  const state = (location.state ?? null) as HistoryLocationState;
  return (
    <ConflictPage
      key={noteId}
      db={db}
      noteId={noteId}
      onDone={() => navigate(boardReturnPath(state?.boardPath))}
    />
  );
}

function HistoryRoute({
  db,
  settings,
}: {
  db: TracepadDatabase;
  settings: BoardSettings;
}) {
  const navigate = useNavigate();
  const location = useLocation();
  const { noteId, versionId } = useParams();
  if (!noteId) return null;

  const base = `/history/${noteId}`;
  const state = (location.state ?? null) as HistoryLocationState;
  const fromHistory = state?.fromHistory === true;
  const boardPath = boardReturnPath(state?.boardPath);

  return (
    <HistoryPage
      key={noteId}
      db={db}
      noteId={noteId}
      versionId={versionId ?? null}
      layout={settings.layout}
      onLayout={settings.onLayout}
      onOpenVersion={(id) => {
        const next = { fromHistory: true, boardPath: state?.boardPath };
        // Switching from one open version to another keeps a single entry, so back returns to the list.
        if (versionId != null)
          navigate(`${base}/${id}`, { replace: true, state: location.state });
        else navigate(`${base}/${id}`, { state: next });
      }}
      onCloseVersion={() => {
        if (fromHistory) navigate(-1);
        else
          navigate(base, {
            replace: true,
            state: state?.boardPath ? { boardPath: state.boardPath } : null,
          });
      }}
      onBackToNote={() =>
        navigate(boardPath, { state: { openNoteId: noteId } })
      }
    />
  );
}
