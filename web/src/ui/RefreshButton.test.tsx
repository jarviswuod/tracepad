import { act, cleanup, fireEvent, render, screen } from "@testing-library/react";
import { readFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { MemoryRouter } from "react-router-dom";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { AppHeader } from "../app/AppShell";
import type { SyncEngine, SyncTrigger } from "../sync/engine";
import { IDLE_SYNC_STATE, type SyncState } from "../sync/status";
import { SyncProvider } from "../sync/SyncProvider";
import { RefreshButton } from "./RefreshButton";

/** Task 37.5: Refresh in the header runs one sync now. */

const auth = vi.hoisted(() => ({ status: "signedIn" as "guest" | "signedIn" }));
vi.mock("../features/auth/AuthContext", () => ({
  useAuth: () => ({
    status: auth.status,
    user: auth.status === "signedIn" ? { id: "u1", email: "ada@example.com" } : null,
    epoch: 0,
    logout: () => Promise.resolve(),
  }),
}));

const engine = vi.hoisted(() => ({
  state: null as unknown as SyncState,
  listener: null as ((state: SyncState) => void) | null,
  triggers: [] as string[],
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
    sync: (trigger: SyncTrigger) => {
      engine.triggers.push(trigger);
      return Promise.resolve();
    },
    start: () => undefined,
    stop: () => undefined,
  }),
}));

const db = {} as never;

function show(patch: Partial<SyncState>) {
  act(() => engine.listener?.({ ...engine.state, ...patch }));
}

beforeEach(() => {
  engine.state = IDLE_SYNC_STATE;
  engine.triggers = [];
  auth.status = "signedIn";
});

afterEach(cleanup);

function mount() {
  render(
    <SyncProvider db={db}>
      <RefreshButton />
    </SyncProvider>,
  );
}

function mountHeaderAt(path: string) {
  render(
    <MemoryRouter initialEntries={[path]}>
      <SyncProvider db={db}>
        <AppHeader />
      </SyncProvider>
    </MemoryRouter>,
  );
}

describe("Refresh", () => {
  it("is a round icon button named Refresh that asks the engine for one manual sync", () => {
    mount();
    const refresh = screen.getByRole("button", { name: "Refresh" });
    expect(refresh).toHaveAttribute("title", "Refresh");
    expect(refresh.querySelector("svg")).not.toBeNull();
    expect(refresh.textContent?.trim() ?? "").toBe("");
    expect(refresh).toBeEnabled();
    fireEvent.click(refresh);
    expect(engine.triggers).toEqual(["manual"]);
  });

  it("is hidden for a guest, who has no sync", () => {
    auth.status = "guest";
    mount();
    expect(screen.queryByRole("button", { name: "Refresh" })).toBeNull();
  });

  it("spins and is disabled while syncing, then comes back", () => {
    mount();
    show({ syncing: true });
    const refresh = screen.getByRole("button", { name: "Refresh" });
    expect(refresh).toBeDisabled();
    expect(refresh).toHaveClass("is-syncing");
    fireEvent.click(refresh);
    expect(engine.triggers).toEqual([]);
    show({ syncing: false });
    expect(refresh).toBeEnabled();
    expect(refresh).not.toHaveClass("is-syncing");
  });

  it("is disabled offline", () => {
    mount();
    show({ online: false });
    expect(screen.getByRole("button", { name: "Refresh" })).toBeDisabled();
    show({ online: true });
    expect(screen.getByRole("button", { name: "Refresh" })).toBeEnabled();
  });

  it("turns once a second, and not at all under reduced motion", () => {
    const sheet = readFileSync(
      resolve(dirname(fileURLToPath(import.meta.url)), "refresh-button.css"),
      "utf8",
    );
    expect(sheet).toMatch(/\.refresh-button\.is-syncing \.icon \{\s*animation: refresh-spin 1s linear infinite;/);
    expect(sheet).toMatch(
      /@media \(prefers-reduced-motion: reduce\) \{\s*\.refresh-button\.is-syncing \.icon \{\s*animation: none;/,
    );
  });

  it("sits just after the sync status on the board, and is gone on history and account pages", () => {
    mountHeaderAt("/home");
    const status = screen.getByRole("status", { name: "Synced" });
    const refresh = screen.getByRole("button", { name: "Refresh" });
    expect(status.nextElementSibling).toBe(refresh);
    cleanup();
    for (const path of ["/history/n1", "/conflict/n1", "/login", "/delete-account"]) {
      mountHeaderAt(path);
      expect(screen.getByRole("status", { name: "Synced" })).toBeInTheDocument();
      expect(screen.queryByRole("button", { name: "Refresh" })).toBeNull();
      cleanup();
    }
  });
});
