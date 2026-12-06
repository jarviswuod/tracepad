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
  await expect(page.getByText("ada@example.com")).toBeVisible();
  await page.getByRole("button", { name: "Log out" }).click();
  await expect(page.getByRole("link", { name: "Log in" })).toBeVisible();
});
test("a guest can reach the login screen from the top bar", async ({
  page,
}) => {
  await page.goto("/home");
  await page.getByRole("link", { name: "Log in" }).click();
  await expect(page).toHaveURL(/\/login$/);
  await expect(page.getByRole("heading", { name: "Log in" })).toBeVisible();
});
