import { useEffect, useRef, useState } from "react";
import { useLocation, useNavigate } from "react-router-dom";
import { fetchVapidKey, savePushSubscription } from "../../api/push";
import type { TracepadDatabase } from "../../data/db";
import { ensureDeviceId } from "../../data/notes";
import type { ReminderWatch } from "../../data/reminders";
import type { Uuid } from "../../domain/types";
import { OPEN_NOTE, OPEN_NOTE_PARAM, notificationNoteId } from "../../sw/push";
import { readyPushManager, subscribeToPush } from "../../sw/pushSubscription";
import { useAuth } from "../auth/AuthContext";
import { startReminderEngine } from "./engine";
import {
  askForNotifications,
  notificationPermission,
  showSystemNotification,
  wasNotificationAsked,
} from "./notify";
import { installReminderAudioPrime, playReminderAlarm } from "./tone";
import "./reminders.css";

type Notice = {
  noteId: Uuid;
  fireAt: string;
  title: string | null;
};

function noticeTitle(title: string | null): string {
  const trimmed = title?.trim() ?? "";
  return trimmed === "" ? "Untitled" : trimmed;
}

/**
 * Signed in with notifications allowed: this browser signs up for the server's backup push, so a
 * reminder still arrives with the tab closed. A failure (offline, server down) tries again when the
 * browser is back online. Nothing happens in dev, where no service worker runs.
 */
function usePushSubscription(db: TracepadDatabase, permission: string) {
  const { status } = useAuth();
  const wanted = status === "signedIn" && permission === "granted";
  useEffect(() => {
    if (!wanted) return;
    let active = true;
    let done = false;
    async function attempt() {
      if (!active || done) return;
      try {
        const pushManager = await readyPushManager();
        if (!pushManager || !active) return;
        await subscribeToPush({
          pushManager,
          deviceId: await ensureDeviceId(db),
          fetchKey: fetchVapidKey,
          save: savePushSubscription,
        });
        done = true;
      } catch {
        // Reminders still fire from the timer while a tab is open.
      }
    }
    void attempt();
    const retry = () => void attempt();
    window.addEventListener("online", retry);
    return () => {
      active = false;
      window.removeEventListener("online", retry);
    };
  }, [db, wanted]);
}

/**
 * While the tab is open: arm local timers, ask once for notifications, and
 * show reminders the tab missed while it was closed. A tapped backup-push
 * notification opens its note here.
 */
export function ReminderRuntime({ db }: { db: TracepadDatabase }) {
  const navigate = useNavigate();
  const location = useLocation();
  const [missed, setMissed] = useState<Notice[]>([]);
  const [inApp, setInApp] = useState<Notice[]>([]);
  const [permission, setPermission] = useState(notificationPermission);
  const [asked, setAsked] = useState(wasNotificationAsked);
  const [hasActive, setHasActive] = useState(false);
  const openRef = useRef<(noteId: Uuid, replace?: boolean) => void>(
    () => undefined,
  );

  function open(noteId: Uuid, replace = false) {
    setMissed((current) => current.filter((item) => item.noteId !== noteId));
    setInApp((current) => current.filter((item) => item.noteId !== noteId));
    navigate("/home", { replace, state: { openNoteId: noteId } });
  }
  openRef.current = open;

  useEffect(() => installReminderAudioPrime(), []);

  usePushSubscription(db, permission);

  // The service worker posts this when a pushed reminder is tapped while this tab is open.
  useEffect(() => {
    if (!("serviceWorker" in navigator)) return;
    const worker = navigator.serviceWorker;
    const onMessage = (event: MessageEvent) => {
      const data: unknown = event.data;
      if (
        typeof data !== "object" ||
        data === null ||
        !("type" in data) ||
        data.type !== OPEN_NOTE
      )
        return;
      const noteId = notificationNoteId(data);
      if (noteId) openRef.current(noteId);
    };
    worker.addEventListener("message", onMessage);
    return () => worker.removeEventListener("message", onMessage);
  }, []);

  // With no tab open, the service worker opens /home?open=<note>.
  const openParam = new URLSearchParams(location.search).get(OPEN_NOTE_PARAM);
  useEffect(() => {
    // Replaced, so Back and a refresh don't open it again.
    if (openParam) openRef.current(openParam, true);
  }, [openParam]);

  useEffect(() => {
    let active = true;
    const engine = startReminderEngine(db, {
      onMissed(watch) {
        if (!active) return;
        setMissed((current) =>
          current.some((item) => item.noteId === watch.noteId)
            ? current
            : [...current, toNotice(watch)],
        );
        showSystemNotification({
          title: noticeTitle(watch.title),
          body: "Missed reminder",
          noteId: watch.noteId,
          onClick: () => openRef.current(watch.noteId),
        });
      },
      onFired(watch) {
        if (!active) return;
        const shown = showSystemNotification({
          title: noticeTitle(watch.title),
          body: "Reminder",
          noteId: watch.noteId,
          onClick: () => openRef.current(watch.noteId),
        });
        playReminderAlarm();
        if (!shown) setInApp((current) => [...current, toNotice(watch)]);
      },
      onWatches(watches) {
        if (!active) return;
        setPermission(notificationPermission());
        setHasActive(
          watches.some(
            (watch) =>
              !watch.paused &&
              (watch.missed || Date.parse(watch.fireAt) > Date.now()),
          ),
        );
      },
    });
    return () => {
      active = false;
      engine.stop();
    };
  }, [db]);

  async function allow() {
    const next = await askForNotifications();
    setAsked(true);
    setPermission(next);
  }

  const explain = hasActive && permission === "default" && !asked;
  const blocked = hasActive && !explain && permission !== "granted";

  return (
    <>
      {explain ? (
        <div className="reminder-ask" role="status">
          <p>
            Tracepad uses notifications to remind you while this tab is open.
          </p>
          <button type="button" onClick={() => void allow()}>
            Allow notifications
          </button>
        </div>
      ) : null}
      {blocked ? (
        <div className="reminder-banner" role="status">
          Notifications are blocked. Reminders show in Tracepad while this tab
          is open.
        </div>
      ) : null}
      {missed.length > 0 ? (
        <div
          className="reminder-notices"
          role="region"
          aria-label="Missed reminders"
        >
          <ul>
            {missed.map((item) => (
              <li key={item.noteId}>
                <button type="button" onClick={() => open(item.noteId)}>
                  {`Missed reminder: ${noticeTitle(item.title)}`}
                </button>
              </li>
            ))}
          </ul>
        </div>
      ) : null}
      {inApp.length > 0 ? (
        <div className="reminder-notices" role="status" aria-label="Reminders">
          <ul>
            {inApp.map((item) => (
              <li key={item.noteId}>
                <button type="button" onClick={() => open(item.noteId)}>
                  {`Reminder: ${noticeTitle(item.title)}`}
                </button>
              </li>
            ))}
          </ul>
        </div>
      ) : null}
    </>
  );
}

function toNotice(watch: ReminderWatch): Notice {
  return { noteId: watch.noteId, fireAt: watch.fireAt, title: watch.title };
}
