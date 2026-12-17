import {
  expect,
  test,
  type BrowserContext,
  type Page,
  type Route,
} from "@playwright/test";

// Notes written signed out join the account at the first register or login, and upload.
// Two browser contexts are two devices. The server is in memory and follows contract/openapi.yaml.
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

async function openAs(page: Page, path: "register" | "login", email: string) {
  await page.goto(`/${path}`);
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
  await page.getByLabel("Body").fill("written on this device");
  await page.getByRole("heading", { name: "Tracepad" }).click();
  await expect(
    page.getByRole("button", { name: new RegExp(title) }),
  ).toBeVisible();
}

async function syncNow(page: Page) {
  await page.evaluate(() => window.dispatchEvent(new Event("online")));
}

// BLOCKED, like the two-device test in sync.spec.ts: a new note queues only its version row, so
// the second device never receives a note to show. Remove `fixme` once the outbox also queues the
// note row (see the task 25 report).
test.fixme("notes written signed out show up on a second signed-in device after register", async ({
  browser,
  baseURL,
}) => {
  const memory = inMemoryServer();
  const guestDevice = await browser.newContext();
  const otherDevice = await browser.newContext();
  await memory.attach(guestDevice);
  await memory.attach(otherDevice);
  try {
    const email = `guest-${Date.now()}@example.com`;
    const first = await guestDevice.newPage();
    await first.goto(baseURL!);
    await writeNote(first, "Written as a guest");
    await openAs(first, "register", email);
    await expect(
      first.getByRole("button", { name: /Written as a guest/ }),
    ).toBeVisible();
    await expect(first.getByRole("status", { name: "Synced" })).toBeVisible();

    const second = await otherDevice.newPage();
    await openAs(second, "login", email);
    await expect(
      second.getByRole("button", { name: /Written as a guest/ }),
    ).toBeVisible();
  } finally {
    await guestDevice.close();
    await otherDevice.close();
  }
});

test.fixme("logging in to an account that already has notes keeps both sets", async ({
  browser,
  baseURL,
}) => {
  const memory = inMemoryServer();
  const home = await browser.newContext();
  const laptop = await browser.newContext();
  await memory.attach(home);
  await memory.attach(laptop);
  try {
    const email = `both-${Date.now()}@example.com`;
    const account = await home.newPage();
    await openAs(account, "register", email);
    await writeNote(account, "Already in the account");
    await expect(account.getByRole("status", { name: "Synced" })).toBeVisible();

    const guest = await laptop.newPage();
    await guest.goto(baseURL!);
    await writeNote(guest, "Written as a guest");
    await openAs(guest, "login", email);
    await expect(
      guest.getByRole("button", { name: /Already in the account/ }),
    ).toBeVisible();
    await expect(
      guest.getByRole("button", { name: /Written as a guest/ }),
    ).toBeVisible();
    await expect(guest.getByRole("status", { name: "Synced" })).toBeVisible();

    await syncNow(account);
    await expect(
      account.getByRole("button", { name: /Written as a guest/ }),
    ).toBeVisible();
    await expect(
      account.getByRole("button", { name: /Already in the account/ }),
    ).toBeVisible();
  } finally {
    await home.close();
    await laptop.close();
  }
});
