import { act, cleanup, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { SyncEngine } from "../sync/engine";
import {
  IDLE_SYNC_STATE,
  syncLabel,
  syncStatus,
  type SyncState,
} from "../sync/status";
import { SyncProvider } from "../sync/SyncProvider";
import { SyncStatus } from "./SyncStatus";

const auth = vi.hoisted(() => ({ status: "signedIn" as "guest" | "signedIn" }));
vi.mock("../features/auth/AuthContext", () => ({
  useAuth: () => ({ status: auth.status }),
}));

const engine = vi.hoisted(() => ({
  state: null as unknown as SyncState,
  listener: null as ((state: SyncState) => void) | null,
  started: 0,
  stopped: 0,
}));
vi.mock("../sync/engine", () => ({
  createSyncEngine: (): Partial<SyncEngine> => ({
    getState: () => engine.state,
    subscribe: (listener) => {
      engine.listener = listener;
      return () => {
        engine.listener = null;
      };
    },
    start: () => {
      engine.started += 1;
    },
    stop: () => {
      engine.stopped += 1;
    },
  }),
}));

const db = {} as never;

function show(patch: Partial<SyncState>) {
  act(() => engine.listener?.({ ...engine.state, ...patch }));
}

beforeEach(() => {
  engine.state = IDLE_SYNC_STATE;
  engine.started = 0;
  engine.stopped = 0;
  auth.status = "signedIn";
});
afterEach(cleanup);

function mount() {
  render(
    <SyncProvider db={db}>
      <SyncStatus />
    </SyncProvider>,
  );
}

describe("sync status", () => {
  it("picks one state, in order: syncing, offline, unreachable, waiting, synced", () => {
    const base = { ...IDLE_SYNC_STATE };
    expect(syncStatus(base)).toEqual({ kind: "synced" });
    expect(syncStatus({ ...base, waiting: 3 })).toEqual({
      kind: "waiting",
      count: 3,
    });
    expect(syncStatus({ ...base, waiting: 3, unreachable: true })).toEqual({
      kind: "unreachable",
    });
    expect(
      syncStatus({ ...base, waiting: 3, unreachable: true, online: false }),
    ).toEqual({ kind: "offline" });
    expect(
      syncStatus({ ...base, waiting: 3, online: false, syncing: true }),
    ).toEqual({ kind: "syncing" });
  });

  it("words each state", () => {
    expect(syncLabel({ kind: "synced" })).toBe("Synced");
    expect(syncLabel({ kind: "syncing" })).toBe("Syncing");
    expect(syncLabel({ kind: "offline" })).toBe("Offline");
    expect(syncLabel({ kind: "waiting", count: 3 })).toBe("3 waiting");
    expect(syncLabel({ kind: "unreachable" })).toBe("Can't reach server");
  });

  it("shows the icon for each state as it changes", () => {
    mount();
    expect(screen.getByRole("status", { name: "Synced" })).toHaveAttribute(
      "data-sync",
      "synced",
    );
    show({ syncing: true });
    expect(screen.getByRole("status", { name: "Syncing" })).toBeInTheDocument();
    show({ syncing: false, online: false });
    expect(screen.getByRole("status", { name: "Offline" })).toBeInTheDocument();
    show({ online: true, waiting: 3 });
    expect(screen.getByRole("status", { name: "3 waiting" })).toHaveTextContent(
      "3 waiting",
    );
    show({ waiting: 0, unreachable: true });
    expect(
      screen.getByRole("status", { name: "Can't reach server" }),
    ).toHaveTextContent("Can't reach server");
  });

  it("drops the words when icon-only (task 37.11), keeping the label as its name", () => {
    render(
      <SyncProvider db={db}>
        <SyncStatus iconOnly />
      </SyncProvider>,
    );
    show({ waiting: 3 });
    const status = screen.getByRole("status", { name: "3 waiting" });
    expect(status).toHaveTextContent("");
    expect(status).toHaveAttribute("title", "3 waiting");
    expect(status.querySelector("svg")).not.toBeNull();
    show({ waiting: 0, unreachable: true });
    expect(screen.getByRole("status", { name: "Can't reach server" })).toHaveTextContent("");
  });
  it("shows nothing for a guest, and starts no sync", () => {
    auth.status = "guest";
    mount();
    expect(screen.queryByRole("status")).toBeNull();
    expect(engine.started).toBe(0);
  });

  it("starts sync for a signed-in account and stops it when the screen goes", () => {
    mount();
    expect(engine.started).toBe(1);
    cleanup();
    expect(engine.stopped).toBe(1);
  });
});
