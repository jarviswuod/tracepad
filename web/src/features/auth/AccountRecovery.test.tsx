import { cleanup, render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { deleteDB } from "idb";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { API_URL } from "../../api/auth";
import { endSession } from "../../api/session";
import { openTracepadDb, type TracepadDatabase } from "../../data/db";
import { commitNoteText, ensureDeviceId } from "../../data/notes";
import { getSignedInUserId, setSignedInUserId } from "../../data/session";
import { AccountMenu } from "./AccountMenu";
import { AuthProvider } from "./AuthContext";
import { DeleteAccountPage } from "./DeleteAccountPage";
import { ForgotPasswordPage } from "./ForgotPasswordPage";
import { LoginPage } from "./LoginPage";
import { ResetPasswordPage } from "./ResetPasswordPage";

const opened: TracepadDatabase[] = [];
const names: string[] = [];
async function open() {
  const name = `tracepad-recovery-${crypto.randomUUID()}`;
  names.push(name);
  const db = await openTracepadDb(name);
  opened.push(db);
  return db;
}

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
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

function renderApp(db: TracepadDatabase | null, at: string) {
  return render(
    <MemoryRouter initialEntries={[at]}>
      <AuthProvider db={db}>
        <AccountMenu db={db} />
        <Routes>
          <Route path="/login" element={<LoginPage />} />
          <Route path="/forgot-password" element={<ForgotPasswordPage />} />
          <Route path="/reset-password" element={<ResetPasswordPage />} />
          <Route path="/delete-account" element={<DeleteAccountPage />} />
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

describe("forgot password screen", () => {
  it("is reached from the login screen", async () => {
    replyWith();
    renderApp(await open(), "/login");
    await userEvent
      .setup()
      .click(await screen.findByRole("link", { name: "Forgot password?" }));
    expect(
      await screen.findByRole("heading", { name: "Forgot your password?" }),
    ).toBeInTheDocument();
  });

  it("checks the email before sending", async () => {
    replyWith();
    renderApp(await open(), "/forgot-password");
    const user = userEvent.setup();
    await user.type(screen.getByLabelText("Email"), "nope");
    await user.click(screen.getByRole("button", { name: "Send link" }));
    expect(
      await screen.findByText("Enter a valid email address."),
    ).toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("asks for the link and answers the same way for any email", async () => {
    replyWith(new Response(null, { status: 202 }));
    renderApp(await open(), "/forgot-password");
    const user = userEvent.setup();
    await user.type(screen.getByLabelText("Email"), " ada@example.com ");
    await user.click(screen.getByRole("button", { name: "Send link" }));
    expect(await screen.findByRole("status")).toHaveTextContent(
      "If that email has an account, we sent a link to it.",
    );
    const [, init] = requestsTo("/auth/password-reset/request")[0];
    expect(JSON.parse(init.body)).toEqual({ email: "ada@example.com" });
  });

  it("says the server can't be reached and keeps the email", async () => {
    replyWith(new TypeError("Failed to fetch"));
    renderApp(await open(), "/forgot-password");
    const user = userEvent.setup();
    await user.type(screen.getByLabelText("Email"), "ada@example.com");
    await user.click(screen.getByRole("button", { name: "Send link" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Can't reach Tracepad right now.",
    );
    expect(screen.getByLabelText("Email")).toHaveValue("ada@example.com");
  });

  it("disables the button while offline and says why", async () => {
    vi.spyOn(navigator, "onLine", "get").mockReturnValue(false);
    replyWith();
    renderApp(await open(), "/forgot-password");
    expect(screen.getByRole("button", { name: "Send link" })).toBeDisabled();
    expect(
      screen.getByText("Resetting a password needs internet."),
    ).toBeInTheDocument();
  });
});

describe("reset password screen", () => {
  it("says the link is incomplete when there is no token", async () => {
    replyWith();
    renderApp(await open(), "/reset-password");
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "This reset link is not complete.",
    );
    expect(
      screen.getByRole("link", { name: "Send a new link" }),
    ).toHaveAttribute("href", "/forgot-password");
  });

  it("checks the new password before sending", async () => {
    replyWith();
    renderApp(await open(), "/reset-password?token=abc");
    const user = userEvent.setup();
    await user.type(screen.getByLabelText("New password"), "short");
    await user.click(screen.getByRole("button", { name: "Set new password" }));
    expect(
      await screen.findByText("Password must be at least 8 characters."),
    ).toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("sends the token and the new password, then points to log in", async () => {
    replyWith(new Response(null, { status: 204 }));
    renderApp(await open(), "/reset-password?token=abc-123_x");
    const user = userEvent.setup();
    await user.type(screen.getByLabelText("New password"), "new password");
    await user.click(screen.getByRole("button", { name: "Set new password" }));
    expect(await screen.findByRole("status")).toHaveTextContent(
      "Your password is changed and every device is logged out.",
    );
    expect(
      within(screen.getByRole("status")).getByRole("link", { name: "Log in" }),
    ).toHaveAttribute("href", "/login");
    const [, init] = requestsTo("/auth/password-reset/confirm")[0];
    expect(JSON.parse(init.body)).toEqual({
      token: "abc-123_x",
      new_password: "new password",
    });
  });

  it("offers a new link when the link is expired or used", async () => {
    replyWith(
      json(410, {
        code: "invalid_token",
        detail: "This reset link has expired or was already used.",
      }),
    );
    renderApp(await open(), "/reset-password?token=old");
    const user = userEvent.setup();
    await user.type(screen.getByLabelText("New password"), "new password");
    await user.click(screen.getByRole("button", { name: "Set new password" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "This reset link has expired or was already used.",
    );
    expect(
      screen.getByRole("link", { name: "Send a new link" }),
    ).toBeInTheDocument();
  });

  it("keeps the form and says so when the server can't be reached", async () => {
    replyWith(new TypeError("Failed to fetch"));
    renderApp(await open(), "/reset-password?token=abc");
    const user = userEvent.setup();
    await user.type(screen.getByLabelText("New password"), "new password");
    await user.click(screen.getByRole("button", { name: "Set new password" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Can't reach Tracepad right now.",
    );
    expect(screen.getByLabelText("New password")).toHaveValue("new password");
  });
});

describe("delete account screen", () => {
  async function signedInDb() {
    const db = await open();
    await setSignedInUserId(db, "u1");
    await commitNoteText(db, {
      noteId: crypto.randomUUID(),
      deviceId: await ensureDeviceId(db),
      openedVersionId: null,
      opened: { title: null, body: null },
      next: { title: "Plans", body: "text" },
    });
    return db;
  }

  it("sends a guest to the board", async () => {
    replyWith();
    renderApp(await open(), "/delete-account");
    expect(await screen.findByText("Notes board")).toBeInTheDocument();
  });

  it("is reached from the account menu", async () => {
    replyWith(json(200, authBody));
    renderApp(await signedInDb(), "/home");
    const user = userEvent.setup();
    await user.click(
      await screen.findByRole("button", { name: "Account: ada@example.com" }),
    );
    const card = within(await screen.findByRole("dialog", { name: "Account" }));
    await user.click(card.getByRole("link", { name: "Delete account" }));
    expect(
      await screen.findByRole("heading", { name: "Delete your account" }),
    ).toBeInTheDocument();
  });

  it("asks for the password before sending anything", async () => {
    replyWith(json(200, authBody));
    renderApp(await signedInDb(), "/delete-account");
    const user = userEvent.setup();
    await user.click(
      await screen.findByRole("button", { name: "Delete account" }),
    );
    expect(await screen.findByText("Enter your password.")).toBeInTheDocument();
    expect(requestsTo("/account/delete")).toHaveLength(0);
  });

  it("keeps the account and the notes when the password is wrong", async () => {
    const db = await signedInDb();
    replyWith(
      json(200, authBody),
      json(403, { code: "wrong_password", detail: "The password is wrong." }),
    );
    renderApp(db, "/delete-account");
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText("Password"), "nope nope");
    await user.click(screen.getByRole("button", { name: "Delete account" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "The password is wrong.",
    );
    expect(await db.count("notes")).toBe(1);
    expect(await getSignedInUserId(db)).toBe("u1");
  });

  it("deletes with the access token, logs out and wipes this device", async () => {
    const db = await signedInDb();
    replyWith(json(200, authBody), new Response(null, { status: 204 }));
    renderApp(db, "/delete-account");
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText("Password"), "correct horse");
    await user.click(screen.getByRole("button", { name: "Delete account" }));
    expect(await screen.findByText("Notes board")).toBeInTheDocument();
    await user.click(await screen.findByRole("button", { name: "Account" }));
    expect(
      within(await screen.findByRole("dialog", { name: "Account" })).getByRole(
        "link",
        { name: "Log in" },
      ),
    ).toBeInTheDocument();
    const [, init] = requestsTo("/account/delete")[0];
    expect(init.method).toBe("POST");
    expect(init.credentials).toBe("include");
    expect(new Headers(init.headers).get("Authorization")).toBe("Bearer tok");
    expect(JSON.parse(init.body)).toEqual({ password: "correct horse" });
    expect(await db.count("notes")).toBe(0);
    expect(await getSignedInUserId(db)).toBeNull();
  });

  it("logs out too when the account was already deleted elsewhere", async () => {
    const db = await signedInDb();
    replyWith(
      json(200, authBody),
      json(401, { code: "account_deleted", detail: "x" }),
    );
    renderApp(db, "/delete-account");
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText("Password"), "correct horse");
    await user.click(screen.getByRole("button", { name: "Delete account" }));
    expect(await screen.findByText("Notes board")).toBeInTheDocument();
    expect(await getSignedInUserId(db)).toBeNull();
  });

  it("keeps everything when the server can't be reached", async () => {
    const db = await signedInDb();
    replyWith(json(200, authBody), new TypeError("offline"));
    renderApp(db, "/delete-account");
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText("Password"), "correct horse");
    await user.click(screen.getByRole("button", { name: "Delete account" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Can't reach Tracepad right now.",
    );
    expect(await db.count("notes")).toBe(1);
  });
});
describe("Tracepad mark on the account pages", () => {
  function expectMarkAboveForm(form: HTMLElement) {
    const mark = form.previousElementSibling;
    expect(mark?.tagName.toLowerCase()).toBe("svg");
    expect(mark).toHaveClass("logo-mark", "auth-logo");
    expect(mark).toHaveAttribute("width", "48");
    expect(mark).toHaveAttribute("aria-hidden", "true");
    expect(form.parentElement?.firstElementChild).toBe(mark);
  }
  it("forgot password shows the 48px mark above the form", async () => {
    replyWith();
    renderApp(await open(), "/forgot-password");
    const title = await screen.findByRole("heading", { name: "Forgot your password?" });
    expectMarkAboveForm(title.closest("form")!);
  });
  it("reset password shows the 48px mark above the form", async () => {
    replyWith();
    renderApp(await open(), "/reset-password?token=abc");
    const title = await screen.findByRole("heading", { name: "Choose a new password" });
    expectMarkAboveForm(title.closest("form")!);
  });
  it("delete account shows the 48px mark above the form", async () => {
    replyWith(json(200, authBody));
    const db = await open();
    await setSignedInUserId(db, "u1");
    renderApp(db, "/delete-account");
    const title = await screen.findByRole("heading", { name: "Delete your account" });
    expectMarkAboveForm(title.closest("form")!);
  });
});
