import {
  cleanup,
  render,
  screen,
  waitFor,
  within,
} from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { deleteDB } from "idb";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { API_URL } from "../../api/auth";
import { endSession } from "../../api/session";
import { openTracepadDb, type TracepadDatabase } from "../../data/db";
import { commitNoteText, ensureDeviceId, setPinned } from "../../data/notes";
import { countPendingOutbox, listPendingOutbox } from "../../data/outbox";
import { getSignedInUserId, setSignedInUserId } from "../../data/session";
import { AccountMenu } from "./AccountMenu";
import { AuthProvider } from "./AuthContext";
import { LoginPage } from "./LoginPage";
import { RegisterPage } from "./RegisterPage";
const opened: TracepadDatabase[] = [];
const names: string[] = [];
async function open() {
  const name = `tracepad-auth-${crypto.randomUUID()}`;
  names.push(name);
  const db = await openTracepadDb(name);
  opened.push(db);
  return db;
}
const json = (
  status: number,
  body: unknown,
  headers: Record<string, string> = {},
) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json", ...headers },
  });
const authBody = {
  access_token: "tok",
  expires_in: 900,
  user: { id: "u1", email: "ada@example.com" },
};
let fetchMock: ReturnType<typeof vi.fn>;
function replyWith(...replies: (Response | Error)[]) {
  fetchMock = vi.fn(async () => {
    const next = replies.shift();
    if (next == null) throw new Error("unexpected request");
    if (next instanceof Error) throw next;
    return next;
  });
  vi.stubGlobal("fetch", fetchMock);
}
function requestsTo(path: string) {
  return fetchMock.mock.calls.filter(
    ([url]) => String(url) === `${API_URL}${path}`,
  );
}
function renderApp(db: TracepadDatabase | null, at = "/login") {
  return render(
    <MemoryRouter initialEntries={[at]}>
      <AuthProvider db={db}>
        <AccountMenu db={db} />
        <Routes>
          <Route path="/login" element={<LoginPage />} />
          <Route path="/register" element={<RegisterPage />} />
          <Route path="/home" element={<p>Notes board</p>} />
        </Routes>
      </AuthProvider>
    </MemoryRouter>,
  );
}
beforeEach(() => {
  endSession();
  vi.spyOn(navigator, "onLine", "get").mockReturnValue(true);
});
afterEach(async () => {
  cleanup();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
  endSession();
  opened.splice(0).forEach((db) => db.close());
  await Promise.all(names.splice(0).map((name) => deleteDB(name)));
});
/** Opens the account card from the header's account button. */
async function openAccount(user = userEvent.setup()) {
  await user.click(await screen.findByRole("button", { name: /^Account/ }));
  return within(await screen.findByRole("dialog", { name: "Account" }));
}
/** Waits until the header shows a guest, then opens the card at its Log in link. */
async function guestLogInLink(user = userEvent.setup()) {
  await screen.findByRole("button", { name: "Account" });
  return (await openAccount(user)).findByRole("link", { name: "Log in" });
}
async function fill(email: string, password: string) {
  const user = userEvent.setup();
  if (email) await user.type(screen.getByLabelText("Email"), email);
  if (password) await user.type(screen.getByLabelText("Password"), password);
  return user;
}
describe("register screen", () => {
  it("shows form errors and sends nothing for a bad email and a short password", async () => {
    replyWith();
    renderApp(await open(), "/register");
    const user = await fill("not-an-email", "short");
    await user.click(screen.getByRole("button", { name: "Create account" }));
    expect(
      await screen.findByText("Enter a valid email address."),
    ).toBeInTheDocument();
    expect(
      screen.getByText("Password must be at least 8 characters."),
    ).toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled();
  });
  it("creates the account, remembers it on the device and opens the board", async () => {
    replyWith(json(201, authBody));
    const db = await open();
    renderApp(db, "/register");
    const user = await fill("ada@example.com", "correct horse");
    await user.click(screen.getByRole("button", { name: "Create account" }));
    expect(await screen.findByText("Notes board")).toBeInTheDocument();
    const [, init] = requestsTo("/auth/register")[0];
    expect(JSON.parse(init.body)).toMatchObject({
      email: "ada@example.com",
      password: "correct horse",
      device_id: await ensureDeviceId(db),
      platform: "web",
    });
    expect(init.credentials).toBe("include");
    expect(await getSignedInUserId(db)).toBe("u1");
    const card = await openAccount(user);
    expect(card.getByText("ada@example.com")).toBeInTheDocument();
  });
  it("attaches guest notes and their pending outbox rows to the new account", async () => {
    replyWith(json(201, authBody));
    const db = await open();
    await commitNoteText(db, {
      noteId: "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
      deviceId: await ensureDeviceId(db),
      openedVersionId: null,
      opened: { title: null, body: null },
      next: { title: "Plans", body: "Written signed out" },
    });
    renderApp(db, "/register");
    const user = await fill("ada@example.com", "correct horse");
    await user.click(screen.getByRole("button", { name: "Create account" }));
    expect(await screen.findByText("Notes board")).toBeInTheDocument();
    const notes = await db.getAll("notes");
    expect(notes).toHaveLength(1);
    expect(notes[0].userId).toBe("u1");
    const waiting = await listPendingOutbox(db);
    expect(waiting.length).toBeGreaterThan(0);
    expect(waiting.every((row) => row.userId === "u1")).toBe(true);
  });
  it("offers to log in when the email is taken", async () => {
    replyWith(
      json(409, {
        code: "email_in_use",
        detail: "That email already has an account.",
      }),
    );
    renderApp(await open(), "/register");
    const user = await fill("ada@example.com", "correct horse");
    await user.click(screen.getByRole("button", { name: "Create account" }));
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("That email already has an account.");
    expect(
      within(alert).getByRole("link", { name: "Log in?" }),
    ).toHaveAttribute("href", "/login");
  });
  it("disables the button while offline and says why", async () => {
    vi.spyOn(navigator, "onLine", "get").mockReturnValue(false);
    replyWith();
    renderApp(await open(), "/register");
    expect(
      screen.getByRole("button", { name: "Create account" }),
    ).toBeDisabled();
    expect(screen.getByText("Registering needs internet.")).toBeInTheDocument();
  });
  it("says the server can't be reached and keeps what was typed", async () => {
    replyWith(new TypeError("Failed to fetch"));
    renderApp(await open(), "/register");
    const user = await fill("ada@example.com", "correct horse");
    await user.click(screen.getByRole("button", { name: "Create account" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Can't reach Tracepad right now. Try again later. Nothing is lost.",
    );
    expect(screen.getByLabelText("Email")).toHaveValue("ada@example.com");
    expect(
      screen.getByRole("button", { name: "Create account" }),
    ).toBeEnabled();
  });
  it("sends one request when the button is clicked twice", async () => {
    replyWith(json(201, authBody));
    renderApp(await open(), "/register");
    const user = await fill("ada@example.com", "correct horse");
    const button = screen.getByRole("button", { name: "Create account" });
    await user.dblClick(button);
    await screen.findByText("Notes board");
    expect(requestsTo("/auth/register")).toHaveLength(1);
  });
});
describe("login screen", () => {
  it("checks the fields before sending", async () => {
    replyWith();
    renderApp(await open());
    const user = await fill("", "");
    await user.click(screen.getByRole("button", { name: "Log in" }));
    expect(
      await screen.findByText("Enter an email address."),
    ).toBeInTheDocument();
    expect(screen.getByText("Enter your password.")).toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled();
  });
  it("gives one vague message for a wrong email or password", async () => {
    replyWith(
      json(401, {
        code: "invalid_credentials",
        detail: "Email or password is wrong.",
      }),
    );
    renderApp(await open());
    const user = await fill("ada@example.com", "nope");
    await user.click(screen.getByRole("button", { name: "Log in" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Email or password is wrong.",
    );
  });
  it("reads the sentence from a problem body's detail, not from message", async () => {
    replyWith(
      json(401, {
        type: "about:blank",
        title: "Unauthorized",
        status: 401,
        code: "invalid_credentials",
        detail: "Email or password is wrong.",
        message: "old field, ignored",
      }),
    );
    renderApp(await open());
    const user = await fill("ada@example.com", "nope");
    await user.click(screen.getByRole("button", { name: "Log in" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Email or password is wrong.",
    );
  });
  it("tells the user to wait after too many tries", async () => {
    replyWith(
      json(
        429,
        { code: "too_many_attempts", detail: "x" },
        { "Retry-After": "300" },
      ),
    );
    renderApp(await open());
    const user = await fill("ada@example.com", "nope");
    await user.click(screen.getByRole("button", { name: "Log in" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Too many tries. Try again in a few minutes.",
    );
  });
  it("signs in and sends this device with the request", async () => {
    replyWith(json(200, authBody));
    const db = await open();
    renderApp(db);
    const user = await fill("ada@example.com", "correct horse");
    await user.click(screen.getByRole("button", { name: "Log in" }));
    expect(await screen.findByText("Notes board")).toBeInTheDocument();
    const body = JSON.parse(requestsTo("/auth/login")[0][1].body);
    expect(body.device_id).toBe(await ensureDeviceId(db));
    expect(body.device_name).toEqual(expect.any(String));
  });
  it("attaches guest notes on the first login on this device", async () => {
    replyWith(json(200, authBody));
    const db = await open();
    await commitNoteText(db, {
      noteId: "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
      deviceId: await ensureDeviceId(db),
      openedVersionId: null,
      opened: { title: null, body: null },
      next: { title: "Plans", body: "Written signed out" },
    });
    renderApp(db);
    const user = await fill("ada@example.com", "correct horse");
    await user.click(screen.getByRole("button", { name: "Log in" }));
    expect(await screen.findByText("Notes board")).toBeInTheDocument();
    expect((await db.getAll("notes")).map((note) => note.userId)).toEqual([
      "u1",
    ]);
  });
  it("refuses an account that is not the one already on this device", async () => {
    const db = await open();
    await setSignedInUserId(db, "someone-else");
    // Refresh at start-up is refused, then the login succeeds as a different user, which is undone.
    replyWith(
      json(401, { code: "invalid_token", detail: "x" }),
      json(200, authBody),
      new Response(null, { status: 204 }),
    );
    renderApp(db);
    expect(await screen.findByRole("status")).toHaveTextContent(
      "Please log in again.",
    );
    const user = await fill("ada@example.com", "correct horse");
    await user.click(screen.getByRole("button", { name: "Log in" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Log out first");
    expect(requestsTo("/auth/logout")).toHaveLength(1);
    expect(await getSignedInUserId(db)).toBe("someone-else");
  });
});
describe("after a reload", () => {
  it("stays a guest, with no request, when no account was stored", async () => {
    replyWith();
    renderApp(await open(), "/home");
    expect(await guestLogInLink()).toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled();
  });
  it("restores the session quietly from the refresh cookie", async () => {
    const db = await open();
    await setSignedInUserId(db, "u1");
    replyWith(json(200, authBody));
    renderApp(db, "/home");
    await screen.findByRole("button", { name: "Account: ada@example.com" });
    const card = await openAccount();
    expect(card.getByText("ada@example.com")).toBeInTheDocument();
    expect(requestsTo("/auth/refresh")).toHaveLength(1);
  });
  it("keeps working as the account when the server cannot be reached", async () => {
    const db = await open();
    await setSignedInUserId(db, "u1");
    replyWith(new TypeError("offline"));
    renderApp(db, "/home");
    await screen.findByRole("button", { name: "Account: signed in" });
    const card = await openAccount();
    expect(card.getByText("Signed in")).toBeInTheDocument();
  });
  it("asks to log in again when the refresh token is refused, and keeps the notes", async () => {
    const db = await open();
    await setSignedInUserId(db, "u1");
    await saveNote(db);
    replyWith(
      json(401, { code: "invalid_token", detail: "Please log in again." }),
    );
    renderApp(db, "/home");
    await screen.findByRole("button", { name: "Account: please log in again" });
    const card = await openAccount();
    expect(card.getByText("Please log in again")).toBeInTheDocument();
    expect(card.getByRole("link", { name: "Log in" })).toHaveAttribute(
      "href",
      "/login",
    );
    expect(await db.count("notes")).toBe(1);
    // A new note waits as its version row and its note row.
    expect(await countPendingOutbox(db)).toBe(2);
  });
});
async function saveNote(db: TracepadDatabase, title = "Plans") {
  await commitNoteText(db, {
    noteId: crypto.randomUUID(),
    deviceId: await ensureDeviceId(db),
    openedVersionId: null,
    opened: { title: null, body: null },
    next: { title, body: "text" },
  });
}
describe("log out", () => {
  async function signedInDb() {
    const db = await open();
    await setSignedInUserId(db, "u1");
    return db;
  }
  it("logs out at once when everything has synced, and wipes the device", async () => {
    const db = await signedInDb();
    await saveNote(db);
    await db.clear("outbox");
    replyWith(json(200, authBody), new Response(null, { status: 204 }));
    renderApp(db, "/home");
    const user = userEvent.setup();
    await user.click((await openAccount(user)).getByRole("button", { name: "Log out" }));
    await screen.findByRole("button", { name: "Account" });
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(await guestLogInLink(user)).toBeInTheDocument();
    expect(requestsTo("/auth/logout")).toHaveLength(1);
    expect(await db.count("notes")).toBe(0);
    expect(await getSignedInUserId(db)).toBeNull();
  });
  it("warns with the number of changes that haven't synced", async () => {
    const db = await signedInDb();
    await saveNote(db, "One");
    await saveNote(db, "Two");
    await db.clear("outbox");
    await saveNote(db, "Three");
    const [note] = (await db.getAll("notes")).filter(
      (n) => !(n.currentVersionId == null),
    );
    await setPinned(db, {
      noteId: note.id,
      pinned: true,
      deviceId: await ensureDeviceId(db),
    });
    replyWith(json(200, authBody));
    renderApp(db, "/home");
    const user = userEvent.setup();
    await user.click((await openAccount(user)).getByRole("button", { name: "Log out" }));
    expect(
      await screen.findByRole("dialog", { name: "3 changes haven't synced" }),
    ).toBeInTheDocument();
    expect(requestsTo("/auth/logout")).toHaveLength(0);
    expect(await db.count("notes")).toBe(3);
  });
  it("uses the singular for one change", async () => {
    const db = await signedInDb();
    await saveNote(db);
    await db.clear("outbox");
    const [note] = await db.getAll("notes");
    await setPinned(db, {
      noteId: note.id,
      pinned: true,
      deviceId: await ensureDeviceId(db),
    });
    replyWith(json(200, authBody));
    renderApp(db, "/home");
    const user = userEvent.setup();
    await user.click((await openAccount(user)).getByRole("button", { name: "Log out" }));
    expect(
      await screen.findByRole("dialog", { name: "1 change hasn't synced" }),
    ).toBeInTheDocument();
  });
  it("keeps everything when the warning is cancelled", async () => {
    const db = await signedInDb();
    await saveNote(db);
    replyWith(json(200, authBody));
    renderApp(db, "/home");
    const user = userEvent.setup();
    await user.click((await openAccount(user)).getByRole("button", { name: "Log out" }));
    await user.click(await screen.findByRole("button", { name: "Cancel" }));
    expect(
      screen.queryByRole("dialog", { name: /haven't synced/ }),
    ).not.toBeInTheDocument();
    expect(await db.count("notes")).toBe(1);
    // A new note waits as its version row and its note row.
    expect(await countPendingOutbox(db)).toBe(2);
    expect(requestsTo("/auth/logout")).toHaveLength(0);
  });
  it("logs out anyway, offline too, and wipes the unsent changes", async () => {
    const db = await signedInDb();
    await saveNote(db);
    replyWith(json(200, authBody), new TypeError("offline"));
    renderApp(db, "/home");
    const user = userEvent.setup();
    await user.click((await openAccount(user)).getByRole("button", { name: "Log out" }));
    await user.click(
      await screen.findByRole("button", { name: "Log out anyway" }),
    );
    await waitFor(async () => expect(await db.count("notes")).toBe(0));
    expect(await guestLogInLink(user)).toBeInTheDocument();
    expect(await countPendingOutbox(db)).toBe(0);
  });
});
describe("Tracepad mark on the account pages", () => {
  function expectMarkAboveForm(form: HTMLElement) {
    const mark = form.previousElementSibling;
    expect(mark?.tagName.toLowerCase()).toBe("svg");
    expect(mark).toHaveClass("logo-mark", "auth-logo");
    expect(mark).toHaveAttribute("width", "48");
    expect(mark).toHaveAttribute("height", "48");
    expect(mark).toHaveAttribute("aria-hidden", "true");
    expect(form.parentElement).toHaveClass("auth-page");
    expect(form.parentElement?.firstElementChild).toBe(mark);
  }
  it.each([
    ["/login", "Log in"],
    ["/register", "Create your account"],
  ])("%s shows the 48px mark above the form", async (at, heading) => {
    replyWith();
    renderApp(await open(), at);
    const title = await screen.findByRole("heading", { name: heading });
    expectMarkAboveForm(title.closest("form")!);
  });
});
