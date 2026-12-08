import {
  expect,
  test,
  type BrowserContext,
  type Page,
  type Route,
} from "@playwright/test";

// Two browser contexts are two devices. One types, the other has the same note open and sees
// "<Device> is editing" with the live text, read-only. When the typing device leaves, the draft
// becomes a version on both. Each run goes against an in-memory server that follows
// contract/openapi.yaml, and against the real local server (docker compose up) when it answers.
// The server's per-device draft rules are tested in server/src/test (DraftSyncApiTest).

const API = "http://localhost:8080";

type Change = {
  seq: number;
  row_id: string;
  device_id: string;
  device_name: string;
  entity_type: string;
  entity_id: string;
  op: string;
  payload: unknown;
  client_at: string;
  received_at: string;
};

function inMemoryServer() {
  const log: Change[] = [];
  const users = new Map<string, string>();
  const deviceNames = new Map<string, string>();
  const cors = (route: Route) => ({
    "Access-Control-Allow-Origin": route.request().headers()["origin"] ?? "*",
    "Access-Control-Allow-Credentials": "true",
    "Access-Control-Allow-Headers": "authorization, content-type",
    "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
  });

  async function handle(route: Route) {
    const request = route.request();
    const url = new URL(request.url());
    const headers = cors(route);
    if (request.method() === "OPTIONS")
      return route.fulfill({ status: 204, headers });
    const json = (status: number, body: unknown) =>
      route.fulfill({
        status,
        headers,
        contentType: "application/json",
        body: JSON.stringify(body),
      });

    if (url.pathname === "/auth/register" || url.pathname === "/auth/login") {
      const body = request.postDataJSON() as {
        email: string;
        device_id: string;
        device_name: string;
      };
      if (!users.has(body.email)) users.set(body.email, crypto.randomUUID());
      deviceNames.set(body.device_id, body.device_name);
      return json(url.pathname === "/auth/register" ? 201 : 200, {
        access_token: "token",
        expires_in: 900,
        user: { id: users.get(body.email), email: body.email },
      });
    }
    if (url.pathname === "/sync/push") {
      const body = request.postDataJSON() as {
        device_id: string;
        rows: {
          id: string;
          entity_type: string;
          entity_id: string;
          op: string;
          payload: unknown;
          client_at: string;
        }[];
      };
      const accepted = body.rows.map((row) => {
        let found = log.find((change) => change.row_id === row.id);
        if (!found) {
          found = {
            seq: log.length + 1,
            row_id: row.id,
            device_id: body.device_id,
            device_name: deviceNames.get(body.device_id) ?? "Browser",
            entity_type: row.entity_type,
            entity_id: row.entity_id,
            op: row.op,
            payload: row.payload,
            client_at: row.client_at,
            received_at: new Date().toISOString(),
          };
          log.push(found);
        }
        return { id: row.id, seq: found.seq };
      });
      return json(200, { accepted, rejected: [], conflicts: [] });
    }
    if (url.pathname === "/sync/pull") {
      const since = Number(url.searchParams.get("since"));
      const changes = log.filter((change) => change.seq > since);
      return json(200, {
        changes,
        bookmark: changes.at(-1)?.seq ?? since,
        has_more: false,
      });
    }
    return json(404, { status: 404, detail: "not found" });
  }

  return {
    attach: (context: BrowserContext) => context.route(`${API}/**`, handle),
  };
}

async function serverIsUp(): Promise<boolean> {
  try {
    const response = await fetch(`${API}/sync/pull`, {
      signal: AbortSignal.timeout(1500),
    });
    return response.status === 401;
  } catch {
    return false;
  }
}

async function signIn(
  page: Page,
  origin: string,
  path: "register" | "login",
  email: string,
) {
  await page.goto(`${origin}/${path}`);
  await page.getByLabel("Email").fill(email);
  await page.getByLabel("Password").fill("correct horse battery");
  await page
    .getByRole("button", {
      name: path === "register" ? "Create account" : "Log in",
    })
    .click();
  await expect(page).toHaveURL(/\/home$/);
}

function card(page: Page, name: string) {
  return page.getByRole("button", { name, exact: true });
}

for (const mode of ["in-memory server", "local server"] as const) {
  test(`one device types, the other sees "is editing"; leaving turns the draft into a version on both (${mode})`, async ({
    browser,
    baseURL,
  }) => {
    // A draft saves 5 seconds after the last keystroke and the open note pulls every 5 seconds.
    test.setTimeout(90_000);
    const real = mode === "local server";
    if (real)
      test.skip(
        !(await serverIsUp()),
        "The local server is not running (docker compose up).",
      );
    // The server allows the origin http://localhost:4173, so the real run uses that host name.
    const origin = real ? "http://localhost:4173" : baseURL!;
    const email = `drafts-${Date.now()}-${Math.floor(Math.random() * 1e6)}@example.com`;
    const memory = inMemoryServer();
    const laptop = await browser.newContext();
    const phone = await browser.newContext();
    if (!real) {
      await memory.attach(laptop);
      await memory.attach(phone);
    }
    try {
      const laptopPage = await laptop.newPage();
      const phonePage = await phone.newPage();

      await signIn(laptopPage, origin, "register", email);
      await laptopPage.getByRole("button", { name: "Take a note" }).click();
      await laptopPage.getByLabel("Title").fill("Groceries");
      await laptopPage.getByLabel("Body").fill("Milk");
      await laptopPage.getByRole("heading", { name: "Tracepad" }).click();
      await expect(card(laptopPage, "Groceries, Milk")).toBeVisible();
      await expect(
        laptopPage.getByRole("status", { name: "Synced" }),
      ).toBeVisible();

      await signIn(phonePage, origin, "login", email);
      await card(phonePage, "Groceries, Milk").click();
      const phoneNote = phonePage.getByRole("dialog", { name: "Note" });
      await expect(phoneNote.getByLabel("Body")).toHaveValue("Milk");

      // The laptop types and keeps the note open.
      await card(laptopPage, "Groceries, Milk").click();
      const laptopNote = laptopPage.getByRole("dialog", { name: "Note" });
      await laptopNote.getByLabel("Body").fill("Milk, Eggs, Bread");

      const editing = phoneNote.getByRole("region", { name: /is editing$/ });
      await expect(editing).toBeVisible({ timeout: 30_000 });
      await expect(editing).toContainText("Milk, Eggs, Bread");
      await expect(editing.getByRole("textbox")).toHaveCount(0);
      // The phone's own text is not touched.
      await expect(phoneNote.getByLabel("Body")).toHaveValue("Milk");

      // The laptop leaves: its draft becomes a version, and the draft is deleted everywhere.
      await laptopNote.getByRole("button", { name: "Close", exact: true }).click();
      await expect(laptopNote).toHaveCount(0);
      await expect(card(laptopPage, "Groceries, Milk, Eggs, Bread")).toBeVisible();
      await expect(editing).toHaveCount(0, { timeout: 30_000 });

      await phoneNote.getByRole("button", { name: "Close", exact: true }).click();
      await expect(phoneNote).toHaveCount(0);
      await expect(card(phonePage, "Groceries, Milk, Eggs, Bread")).toBeVisible({
        timeout: 15_000,
      });
      const phoneDrafts = await phonePage.evaluate(
        () =>
          new Promise<number>((resolve, reject) => {
            const open = indexedDB.open("tracepad");
            open.onerror = () => reject(open.error);
            open.onsuccess = () => {
              const count = open.result
                .transaction("drafts", "readonly")
                .objectStore("drafts")
                .count();
              count.onsuccess = () => resolve(count.result);
              count.onerror = () => reject(count.error);
            };
          }),
      );
      expect(phoneDrafts).toBe(0);
    } finally {
      await laptop.close();
      await phone.close();
    }
  });
}
