import { expect, test } from "@playwright/test";
// These run in a real browser with no server. Anything sent to the server is answered here.
test("the register form checks the fields before sending anything", async ({
  page,
}) => {
  let sent = 0;
  await page.route("**/auth/**", (route) => {
    sent += 1;
    return route.abort();
  });
  await page.goto("/register");
  await page.getByLabel("Email").fill("nope");
  await page.getByLabel("Password").fill("short");
  await page.getByRole("button", { name: "Create account" }).click();
  await expect(page.getByText("Enter a valid email address.")).toBeVisible();
  await expect(
    page.getByText("Password must be at least 8 characters."),
  ).toBeVisible();
  expect(sent).toBe(0);
});
test("register, then log out, against a stubbed server", async ({ page }) => {
  const account = {
    access_token: "tok",
    expires_in: 900,
    user: { id: "u1", email: "ada@example.com" },
  };
  await page.route("**/auth/register", (route) =>
    route.fulfill({
      status: 201,
      contentType: "application/json",
      body: JSON.stringify(account),
    }),
  );
  await page.route("**/auth/logout", (route) => route.fulfill({ status: 204 }));
  await page.goto("/register");
  await page.getByLabel("Email").fill("ada@example.com");
  await page.getByLabel("Password").fill("correct horse");
  await page.getByRole("button", { name: "Create account" }).click();
  await expect(page).toHaveURL(/\/home$/);
  // The header shows the letter avatar; the card holds the email and Log out.
  const button = page.getByRole("button", { name: "Account: ada@example.com" });
  await expect(button).toHaveText("A");
  await button.click();
  const card = page.getByRole("dialog", { name: "Account" });
  await expect(card.getByText("ada@example.com")).toBeVisible();
  await card.getByRole("button", { name: "Log out" }).click();
  await expect(card).toHaveCount(0);
  await expect(page.getByRole("button", { name: "Account" })).toBeFocused();
  // Log in again from the guest card.
  await page.route("**/auth/login", (route) =>
    route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify(account),
    }),
  );
  await page.getByRole("button", { name: "Account" }).click();
  await card.getByRole("link", { name: "Log in" }).click();
  await expect(page).toHaveURL(/\/login$/);
  await page.getByLabel("Email").fill("ada@example.com");
  await page.getByLabel("Password").fill("correct horse");
  await page.locator("form").getByRole("button", { name: "Log in" }).click();
  await expect(page).toHaveURL(/\/home$/);
  await expect(button).toHaveText("A");
});
test("the account button and card sit and look as approved", async ({
  page,
}) => {
  await page.emulateMedia({ colorScheme: "light" });
  await page.setViewportSize({ width: 1280, height: 800 });
  await page.goto("/home");
  const header = page.locator("header.top-bar");
  const button = page.getByRole("button", { name: "Account", exact: true });
  await expect(button).toHaveCSS("width", "48px");
  await expect(button).toHaveCSS("height", "48px");
  await expect(button).toHaveCSS("border-radius", "50%");
  await expect(button.locator("svg")).toHaveCSS("width", "32px");
  await expect(button.locator("svg")).toHaveCSS("color", "rgb(90, 100, 120)");
  const headerBox = (await header.boundingBox())!;
  const buttonBox = (await button.boundingBox())!;
  expect(
    Math.round(headerBox.x + headerBox.width - (buttonBox.x + buttonBox.width)),
  ).toBe(8);
  // The last control in the header.
  expect(
    await header.evaluate((node) => node.lastElementChild?.className),
  ).toBe("account-menu");
  await button.click();
  const card = page.getByRole("dialog", { name: "Account" });
  const cardBox = (await card.boundingBox())!;
  expect(Math.round(cardBox.width)).toBe(360);
  expect(Math.round(cardBox.y - (headerBox.y + headerBox.height))).toBe(8);
  expect(
    Math.abs(cardBox.x + cardBox.width - (buttonBox.x + buttonBox.width)),
  ).toBeLessThan(1);
  await expect(card).toHaveCSS("border-radius", "28px");
  await expect(card).toHaveCSS("padding", "16px 24px 24px");
  await expect(card).toHaveCSS("background-color", "rgb(255, 255, 255)");
  const close = card.getByRole("button", { name: "Close" });
  await expect(close).toBeFocused();
  await expect(close).toHaveCSS("width", "40px");
  const login = card.getByRole("link", { name: "Log in" });
  const create = card.getByRole("link", { name: "Create account" });
  await expect(login).toHaveCSS("height", "40px");
  await expect(login).toHaveCSS("background-color", "rgb(8, 13, 24)");
  await expect(create).toHaveCSS("border-top-color", "rgb(138, 147, 166)");
  const loginBox = (await login.boundingBox())!;
  const createBox = (await create.boundingBox())!;
  // Full width inside the 24px side padding, 8px apart.
  expect(Math.round(loginBox.width)).toBe(360 - 48);
  expect(Math.round(createBox.y - (loginBox.y + loginBox.height))).toBe(8);
  await page.keyboard.press("Escape");
  await expect(card).toHaveCount(0);
  await expect(button).toBeFocused();
  // A narrow window keeps the card 8px in from each side at most.
  await page.setViewportSize({ width: 340, height: 700 });
  await button.click();
  expect(Math.round((await card.boundingBox())!.width)).toBeLessThanOrEqual(
    340 - 16,
  );
});
test("a guest can reach the login screen from the top bar", async ({
  page,
}) => {
  await page.goto("/home");
  await page.getByRole("button", { name: "Account" }).click();
  const card = page.getByRole("dialog", { name: "Account" });
  await expect(card.getByText("Not signed in")).toBeVisible();
  await card.getByRole("link", { name: "Log in" }).click();
  await expect(page).toHaveURL(/\/login$/);
  await expect(card).toHaveCount(0);
  await expect(page.getByRole("heading", { name: "Log in" })).toBeVisible();
});
