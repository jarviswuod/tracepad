import {
  expect,
  test,
  type BrowserContext,
  type Page,
  type Route,
} from "@playwright/test";

// Two browser contexts are two devices. The in-memory server below follows contract/openapi.yaml and the
// conflict rule: the edit that reaches it first merges, and a later edit on a parent that is no longer
// current gets a conflict row. The real server's rules are tested in server/src/test (ConflictApiTest).
const API = "http://localhost:8080";

type Change = {
  seq: number;
  row_id: string;
  device_id: string;
  entity_type: string;
  entity_id: string;
  op: string;
  payload: Record<string, unknown>;
  client_at: string;
  received_at: string;
};

type ConflictRow = {
  id: string;
  note_id: string;
  merged_version_id: string;
  conflicting_version_id: string;
  detected_at: string;
  resolved_at: string | null;
  chosen_version_id: string | null;
};

function conflictServer() {
  const log: Change[] = [];
  const current = new Map<string, string | null>();
  const conflicts = new Map<string, ConflictRow>();
  const users = new Map<string, string>();

  function append(
    deviceId: string,
    row: Omit<Change, "seq" | "device_id" | "received_at">,
  ): Change {
    const change = {
      ...row,
      seq: log.length + 1,
      device_id: deviceId,
      received_at: new Date().toISOString(),
    };
    log.push(change);
    return change;
  }

  function push(body: { device_id: string; rows: any[] }) {
    const accepted: { id: string; seq: number }[] = [];
    const flagged: ConflictRow[] = [];
    for (const row of body.rows) {
      const known = log.find((change) => change.row_id === row.id);
      if (known) {
        accepted.push({ id: row.id, seq: known.seq });
        continue;
      }
      const payload = { ...row.payload };
      if (row.entity_type === "note" && current.has(row.entity_id)) {
        // An existing note's pointer moves only through versions and picks.
        payload.current_version_id = current.get(row.entity_id);
      } else if (row.entity_type === "note") {
        current.set(row.entity_id, payload.current_version_id as string);
      }
      const change = append(body.device_id, {
        ...row,
        row_id: row.id,
        payload,
      });
      accepted.push({ id: row.id, seq: change.seq });
      if (row.entity_type === "version") {
        const noteId = payload.note_id as string;
        const parent = payload.parent_version_id as string | null;
        const now = current.get(noteId) ?? null;
        const open = [...conflicts.values()].find(
          (c) =>
            c.note_id === noteId &&
            c.resolved_at == null &&
            c.conflicting_version_id === parent,
        );
        if (now == null || parent == null || parent === now) {
          if (!(now != null && parent == null))
            current.set(noteId, row.entity_id);
        } else if (open) {
          open.conflicting_version_id = row.entity_id;
          flagged.push(open);
        } else {
          const created: ConflictRow = {
            id: crypto.randomUUID(),
            note_id: noteId,
            merged_version_id: now,
            conflicting_version_id: row.entity_id,
            detected_at: new Date().toISOString(),
            resolved_at: null,
            chosen_version_id: null,
          };
          conflicts.set(created.id, created);
          flagged.push(created);
        }
      }
      if (row.entity_type === "conflict") {
        const stored = conflicts.get(row.entity_id)!;
        stored.resolved_at = payload.resolved_at as string;
        stored.chosen_version_id = payload.chosen_version_id as string;
        current.set(stored.note_id, stored.chosen_version_id);
        change.payload = { ...stored };
      }
    }
    for (const conflict of flagged) {
      append(body.device_id, {
        row_id: crypto.randomUUID(),
        entity_type: "conflict",
        entity_id: conflict.id,
        op: "create",
        payload: { ...conflict },
        client_at: conflict.detected_at,
      });
    }
    return { accepted, rejected: [], conflicts: flagged };
  }

  async function handle(route: Route) {
    const request = route.request();
    const url = new URL(request.url());
    const headers = {
      "Access-Control-Allow-Origin": request.headers()["origin"] ?? "*",
      "Access-Control-Allow-Credentials": "true",
      "Access-Control-Allow-Headers": "authorization, content-type",
      "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
    };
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
      const body = request.postDataJSON() as { email: string };
      if (!users.has(body.email)) users.set(body.email, crypto.randomUUID());
      return json(url.pathname === "/auth/register" ? 201 : 200, {
        access_token: "token",
        expires_in: 900,
        user: { id: users.get(body.email), email: body.email },
      });
    }
    if (url.pathname === "/sync/push")
      return json(200, push(request.postDataJSON()));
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

async function signIn(page: Page, path: "register" | "login", email: string) {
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

async function editBody(page: Page, card: string, body: string) {
  await page.getByRole("button", { name: card, exact: true }).click();
  const dialog = page.getByRole("dialog", { name: "Note" });
  await dialog.getByLabel("Body").fill(body);
  await dialog.getByRole("button", { name: "Close", exact: true }).click();
  await expect(dialog).toHaveCount(0);
}

async function reconnect(context: BrowserContext, page: Page) {
  await context.setOffline(false);
  await page.evaluate(() => window.dispatchEvent(new Event("online")));
  await expect(page.getByRole("status", { name: "Synced" })).toBeVisible();
}

test("two offline edits of one note: the first to sync merges, the later gets a badge, and a pick syncs", async ({
  browser,
}) => {
  const server = conflictServer();
  const laptop = await browser.newContext();
  const phone = await browser.newContext();
  await server.attach(laptop);
  await server.attach(phone);
  try {
    const email = `conflict-${Date.now()}@example.com`;
    const laptopPage = await laptop.newPage();
    await signIn(laptopPage, "register", email);
    await laptopPage.getByRole("button", { name: "Take a note" }).click();
    await laptopPage.getByLabel("Title").fill("Groceries");
    await laptopPage.getByLabel("Body").fill("Milk Eggs");
    await laptopPage.getByRole("heading", { name: "Tracepad" }).click();
    await expect(
      laptopPage.getByRole("button", {
        name: "Groceries, Milk Eggs",
        exact: true,
      }),
    ).toBeVisible();
    await expect(
      laptopPage.getByRole("status", { name: "Synced" }),
    ).toBeVisible();

    const phonePage = await phone.newPage();
    await signIn(phonePage, "login", email);
    await expect(
      phonePage.getByRole("button", {
        name: "Groceries, Milk Eggs",
        exact: true,
      }),
    ).toBeVisible();

    await laptop.setOffline(true);
    await phone.setOffline(true);
    await editBody(laptopPage, "Groceries, Milk Eggs", "Milk Eggs Bread");
    await editBody(phonePage, "Groceries, Milk Eggs", "Milk Eggs Tea");

    // The laptop reaches the server first, so its edit merges.
    await reconnect(laptop, laptopPage);
    await reconnect(phone, phonePage);
    const merged = phonePage.getByRole("button", {
      name: "Groceries, Milk Eggs Bread",
      exact: true,
    });
    await expect(merged).toBeVisible();
    await expect(
      phonePage.getByRole("button", {
        name: "Conflict: compare versions of Groceries, Milk Eggs Bread",
      }),
    ).toBeVisible();

    await laptopPage.evaluate(() => window.dispatchEvent(new Event("online")));
    const badge = laptopPage.getByRole("button", {
      name: "Conflict: compare versions of Groceries, Milk Eggs Bread",
    });
    await expect(badge).toBeVisible();
    await badge.click();

    const outgoing = laptopPage.getByRole("region", {
      name: "Outgoing version",
    });
    const incoming = laptopPage.getByRole("region", {
      name: "Incoming version",
    });
    await expect(outgoing.locator(".diff-removed")).toHaveText("Bread");
    await expect(incoming.locator(".diff-added")).toHaveText("Tea");
    await expect(outgoing.locator(".diff-removed")).toHaveCSS(
      "color",
      "rgb(217, 48, 37)",
    );
    await expect(incoming.locator(".diff-added")).toHaveCSS(
      "color",
      "rgb(11, 128, 67)",
    );
    await incoming.getByRole("button", { name: "Keep incoming" }).click();

    await expect(
      laptopPage.getByRole("button", {
        name: "Groceries, Milk Eggs Tea",
        exact: true,
      }),
    ).toBeVisible();
    await expect(
      laptopPage.getByRole("button", { name: /^Conflict:/ }),
    ).toHaveCount(0);
    await expect(
      laptopPage.getByRole("status", { name: "Synced" }),
    ).toBeVisible();

    await phonePage.evaluate(() => window.dispatchEvent(new Event("online")));
    await expect(
      phonePage.getByRole("button", {
        name: "Groceries, Milk Eggs Tea",
        exact: true,
      }),
    ).toBeVisible();
    await expect(
      phonePage.getByRole("button", { name: /^Conflict:/ }),
    ).toHaveCount(0);
  } finally {
    await laptop.close();
    await phone.close();
  }
});
