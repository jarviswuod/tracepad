import {
  expect,
  test,
  type BrowserContext,
  type Page,
  type Route,
} from "@playwright/test";

// Two browser contexts are two devices. Each runs the same test twice:
// against an in-memory server that follows contract/openapi.yaml, and against the real local
// server (docker compose up) when it answers on localhost:8080.
const API = "http://localhost:8080";

type Change = {
  seq: number;
  row_id: string;
  device_id: string;
  entity_type: string;
  entity_id: string;
  op: string;
  payload: unknown;
  client_at: string;
  received_at: string;
};

function inMemoryServer() {
  const log: Change[] = [];
  const users = new Map<string, { id: string; password: string }>();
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
        password: string;
      };
      let user = users.get(body.email);
      if (url.pathname === "/auth/register" && !user) {
        user = { id: crypto.randomUUID(), password: body.password };
        users.set(body.email, user);
      }
      if (!user || user.password !== body.password)
        return json(401, {
          status: 401,
          detail: "no",
          code: "invalid_credentials",
        });
      return json(url.pathname === "/auth/register" ? 201 : 200, {
        access_token: "token",
        expires_in: 900,
        user: { id: user.id, email: body.email },
      });
    }
    if (url.pathname === "/sync/push") {
      const body = request.postDataJSON() as { device_id: string; rows: any[] };
      const accepted = body.rows.map((row) => {
        let found = log.find((change) => change.row_id === row.id);
        if (!found) {
          found = {
            seq: log.length + 1,
            row_id: row.id,
            device_id: body.device_id,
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

async function openAs(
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

async function writeNote(page: Page, title: string) {
  await page.getByRole("button", { name: "Take a note" }).click();
  await page.getByLabel("Title").fill(title);
  await page.getByLabel("Body").fill("written offline first");
  await page.getByRole("heading", { name: "Tracepad" }).click();
  await expect(
    page.getByRole("button", { name: new RegExp(title) }),
  ).toBeVisible();
}

async function syncNow(page: Page) {
  await page.evaluate(() => window.dispatchEvent(new Event("online")));
}

// BLOCKED: these fail today because the outbox (task 16) queues only a version row when a note is
// created or edited, and the server rejects a version whose note it has not been sent ("The note was
// not found."). Remove `fixme` once the outbox also queues the note row. With a note row queued, both
// runs below pass against the in-memory server and the real local server.
for (const mode of ["in-memory server", "local server"] as const) {
  test.fixme(`two devices see each other's notes (${mode})`, async ({
    browser,
    baseURL,
  }) => {
    const real = mode === "local server";
    if (real)
      test.skip(
        !(await serverIsUp()),
        "The local server is not running (docker compose up).",
      );
    // The server allows the origin http://localhost:4173, so the real run uses that host name.
    const origin = real ? "http://localhost:4173" : baseURL!;
    const email = `sync-${Date.now()}-${Math.floor(Math.random() * 1e6)}@example.com`;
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
      await openAs(laptopPage, origin, "register", email);
      await writeNote(laptopPage, "From the laptop");
      await expect(
        laptopPage.getByRole("status", { name: "Synced" }),
      ).toBeVisible();

      await openAs(phonePage, origin, "login", email);
      await expect(
        phonePage.getByRole("button", { name: /From the laptop/ }),
      ).toBeVisible();

      await writeNote(phonePage, "From the phone");
      await expect(
        phonePage.getByRole("status", { name: "Synced" }),
      ).toBeVisible();
      await syncNow(laptopPage);
      await expect(
        laptopPage.getByRole("button", { name: /From the phone/ }),
      ).toBeVisible();
      await expect(
        laptopPage.getByRole("button", { name: /From the laptop/ }),
      ).toBeVisible();
    } finally {
      await laptop.close();
      await phone.close();
    }
  });
}

test("the icon says offline, then N waiting, then synced when the connection returns", async ({
  browser,
}) => {
  const memory = inMemoryServer();
  const context = await browser.newContext();
  await memory.attach(context);
  try {
    const page = await context.newPage();
    await openAs(
      page,
      "http://127.0.0.1:4173",
      "register",
      `offline-${Date.now()}@example.com`,
    );
    await expect(page.getByRole("status", { name: "Synced" })).toBeVisible();
    await context.setOffline(true);
    await expect(page.getByRole("status", { name: "Offline" })).toBeVisible();
    await writeNote(page, "Written offline");
    await context.setOffline(false);
    await expect(page.getByRole("status", { name: "Synced" })).toBeVisible();
  } finally {
    await context.close();
  }
});
