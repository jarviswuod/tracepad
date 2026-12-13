import { cleanup, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { deleteDB } from "idb";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { openTracepadDb, type TracepadDatabase } from "../../data/db";
import { commitNoteText, ensureDeviceId } from "../../data/notes";
import type { SyncStatus } from "../../sync/status";
import { AccountMenu } from "./AccountMenu";
import type { AuthStatus } from "./AuthContext";

const mocks = vi.hoisted(() => ({
  auth: {
    status: "guest" as AuthStatus,
    user: null as { id: string; email: string } | null,
    logout: (() => Promise.resolve()) as () => Promise<void>,
  },
  sync: null as SyncStatus | null,
}));

vi.mock("./AuthContext", () => ({ useAuth: () => mocks.auth }));
vi.mock("../../sync/SyncProvider", () => ({
  useSyncStatus: () => mocks.sync,
}));

const opened: TracepadDatabase[] = [];
const names: string[] = [];

async function open() {
  const name = `tracepad-account-${crypto.randomUUID()}`;
  names.push(name);
  const db = await openTracepadDb(name);
  opened.push(db);
  return db;
}

function as(status: AuthStatus, email: string | null = "ann@example.com") {
  mocks.auth.status = status;
  mocks.auth.user = status === "guest" || email == null ? null : { id: "u1", email };
}

function renderMenu(db: TracepadDatabase | null = null) {
  return render(
    <MemoryRouter initialEntries={["/home"]}>
      <p>Outside the card</p>
      <AccountMenu db={db} />
      <Routes>
        <Route path="/home" element={<p>Notes board</p>} />
        <Route path="/login" element={<p>Login page</p>} />
        <Route path="/register" element={<p>Register page</p>} />
        <Route path="/delete-account" element={<p>Delete page</p>} />
      </Routes>
    </MemoryRouter>,
  );
}

async function openCard(name: string) {
  const user = userEvent.setup();
  const button = screen.getByRole("button", { name });
  await user.click(button);
  const card = await screen.findByRole("dialog", { name: "Account" });
  return { user, button, card };
}

beforeEach(() => {
  as("guest");
  mocks.sync = null;
  mocks.auth.logout = vi.fn(() => Promise.resolve());
});

afterEach(async () => {
  cleanup();
  vi.restoreAllMocks();
  opened.splice(0).forEach((db) => db.close());
  await Promise.all(names.splice(0).map((name) => deleteDB(name)));
});

describe("the account button", () => {
  it("shows nothing while the login is being restored", () => {
    as("restoring");
    const { container } = renderMenu();
    expect(container.querySelector(".account-menu")).toBeNull();
  });

  it("shows the account icon for a guest, named Account", () => {
    renderMenu();
    const button = screen.getByRole("button", { name: "Account" });
    expect(button).toHaveClass("account-button");
    expect(button).toHaveAttribute("aria-expanded", "false");
    expect(button.querySelector(".account-guest-icon svg")).not.toBeNull();
    expect(button).toHaveTextContent("");
  });

  it("shows the email's first letter, uppercase, once signed in", () => {
    as("signedIn", "ann@example.com");
    renderMenu();
    const button = screen.getByRole("button", {
      name: "Account: ann@example.com",
    });
    expect(button.querySelector(".account-avatar-small")).toHaveTextContent(
      /^A$/,
    );
    expect(button.querySelector(".account-expired-dot")).toBeNull();
  });

  it("adds a red dot when the login has expired", () => {
    as("expired", "ann@example.com");
    renderMenu();
    const button = screen.getByRole("button", {
      name: "Account: please log in again",
    });
    expect(button.querySelector(".account-avatar-small")).toHaveTextContent("A");
    expect(button.querySelector(".account-expired-dot")).not.toBeNull();
  });

  it("is the only account control: no inline email or links in the header", () => {
    as("signedIn");
    renderMenu();
    expect(screen.queryByText("ann@example.com")).toBeNull();
    expect(screen.queryByRole("link", { name: "Delete account" })).toBeNull();
    expect(screen.queryByRole("button", { name: "Log out" })).toBeNull();
    expect(document.querySelector(".account-email")).toBeNull();
  });
});

describe("the account card", () => {
  it("offers a guest Log in and Create account", async () => {
    renderMenu();
    const { card, button } = await openCard("Account");
    expect(button).toHaveAttribute("aria-expanded", "true");
    expect(within(card).getByText("Not signed in")).toBeInTheDocument();
    expect(
      within(card).getByText(
        "Your notes are saved in this browser. Log in to sync them with your other devices.",
      ),
    ).toBeInTheDocument();
    expect(within(card).getByRole("link", { name: "Log in" })).toHaveAttribute(
      "href",
      "/login",
    );
    expect(
      within(card).getByRole("link", { name: "Create account" }),
    ).toHaveAttribute("href", "/register");
    expect(within(card).queryByRole("button", { name: "Log out" })).toBeNull();
  });

  it("shows the email, the sync state, Log out and Delete account when signed in", async () => {
    as("signedIn", "ann@example.com");
    mocks.sync = { kind: "waiting", count: 2 };
    renderMenu();
    const { card } = await openCard("Account: ann@example.com");
    expect(card.querySelector(".account-avatar-large")).toHaveTextContent("A");
    expect(within(card).getByText("ann@example.com")).toHaveClass(
      "account-card-email",
    );
    expect(within(card).getByText("2 waiting")).toHaveClass(
      "account-card-sync",
    );
    expect(
      within(card).getByRole("button", { name: "Log out" }),
    ).toBeInTheDocument();
    expect(
      within(card).getByRole("link", { name: "Delete account" }),
    ).toHaveAttribute("href", "/delete-account");
    expect(card.querySelector("hr.account-card-divider")).not.toBeNull();
  });

  it("asks to log in again when the login has expired, above Log out", async () => {
    as("expired", "ann@example.com");
    renderMenu();
    const { card } = await openCard("Account: please log in again");
    expect(within(card).getByText("Please log in again")).toBeInTheDocument();
    const login = within(card).getByRole("link", { name: "Log in" });
    const logout = within(card).getByRole("button", { name: "Log out" });
    expect(login).toHaveAttribute("href", "/login");
    expect(
      login.compareDocumentPosition(logout) & Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy();
    expect(within(card).queryByRole("link", { name: "Delete account" })).toBeNull();
  });

  it("moves focus in on open, and Esc closes it and puts focus back on the button", async () => {
    as("signedIn");
    renderMenu();
    const { user, button, card } = await openCard("Account: ann@example.com");
    expect(card).toContainElement(document.activeElement as HTMLElement);
    await user.keyboard("{Escape}");
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(button).toHaveFocus();
    expect(button).toHaveAttribute("aria-expanded", "false");
  });

  it("keeps Tab inside the card", async () => {
    as("signedIn");
    renderMenu();
    const { user, card } = await openCard("Account: ann@example.com");
    const close = within(card).getByRole("button", { name: "Close" });
    const remove = within(card).getByRole("link", { name: "Delete account" });
    expect(close).toHaveFocus();
    await user.tab({ shift: true });
    expect(remove).toHaveFocus();
    await user.tab();
    expect(close).toHaveFocus();
  });

  it("closes from the X and from a click outside, with focus back on the button", async () => {
    renderMenu();
    let { user, button, card } = await openCard("Account");
    await user.click(within(card).getByRole("button", { name: "Close" }));
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(button).toHaveFocus();
    ({ user, button } = await openCard("Account"));
    await user.click(screen.getByText("Outside the card"));
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(button).toHaveFocus();
  });

  it("closes when a link is followed", async () => {
    renderMenu();
    const { user, card } = await openCard("Account");
    await user.click(within(card).getByRole("link", { name: "Create account" }));
    expect(await screen.findByText("Register page")).toBeInTheDocument();
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });
});

describe("log out from the card", () => {
  it("logs out at once and closes when everything has synced", async () => {
    as("signedIn");
    renderMenu(await open());
    const { user, card, button } = await openCard("Account: ann@example.com");
    await user.click(within(card).getByRole("button", { name: "Log out" }));
    await waitFor(() =>
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument(),
    );
    expect(mocks.auth.logout).toHaveBeenCalledTimes(1);
    expect(button).toHaveFocus();
  });

  it("warns over the card with two unsent changes, and Log out anyway logs out", async () => {
    as("signedIn");
    const db = await open();
    // A new note waits as its version row and its note row.
    await commitNoteText(db, {
      noteId: crypto.randomUUID(),
      deviceId: await ensureDeviceId(db),
      openedVersionId: null,
      opened: { title: null, body: null },
      next: { title: "Plans", body: "text" },
    });
    renderMenu(db);
    const { user, card } = await openCard("Account: ann@example.com");
    await user.click(within(card).getByRole("button", { name: "Log out" }));
    const warning = await screen.findByRole("dialog", {
      name: "2 changes haven't synced",
    });
    expect(
      within(warning).getByText(
        "Logging out now removes them from this device for good.",
      ),
    ).toBeInTheDocument();
    expect(screen.getByRole("dialog", { name: "Account" })).toBeInTheDocument();
    expect(mocks.auth.logout).not.toHaveBeenCalled();
    await user.click(
      within(warning).getByRole("button", { name: "Log out anyway" }),
    );
    await waitFor(() =>
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument(),
    );
    expect(mocks.auth.logout).toHaveBeenCalledTimes(1);
  });

  it("cancelling the warning keeps the card open", async () => {
    as("signedIn");
    const db = await open();
    await commitNoteText(db, {
      noteId: crypto.randomUUID(),
      deviceId: await ensureDeviceId(db),
      openedVersionId: null,
      opened: { title: null, body: null },
      next: { title: "Plans", body: "text" },
    });
    renderMenu(db);
    const { user, card } = await openCard("Account: ann@example.com");
    await user.click(within(card).getByRole("button", { name: "Log out" }));
    await user.click(await screen.findByRole("button", { name: "Cancel" }));
    expect(screen.getByRole("dialog", { name: "Account" })).toBeInTheDocument();
    expect(within(card).getByRole("button", { name: "Log out" })).toHaveFocus();
    expect(mocks.auth.logout).not.toHaveBeenCalled();
  });
});
