import { expect, test } from "@playwright/test";

// These run in a real browser with no server. Anything sent to the server is answered here.
test("forgot password: the login screen links to it and the request is sent", async ({
  page,
}) => {
  let body: unknown = null;
  await page.route("**/auth/password-reset/request", (route) => {
    body = route.request().postDataJSON();
    return route.fulfill({ status: 202 });
  });
  await page.goto("/login");
  await page.getByRole("link", { name: "Forgot password?" }).click();
  await expect(page).toHaveURL(/\/forgot-password$/);
  await page.getByLabel("Email").fill("ada@example.com");
  await page.getByRole("button", { name: "Send link" }).click();
  await expect(
    page.getByText("If that email has an account, we sent a link to it."),
  ).toBeVisible();
  expect(body).toEqual({ email: "ada@example.com" });
});

test("reset password: the emailed link sets a new password", async ({
  page,
}) => {
  let body: unknown = null;
  await page.route("**/auth/password-reset/confirm", (route) => {
    body = route.request().postDataJSON();
    return route.fulfill({ status: 204 });
  });
  await page.goto("/reset-password?token=abc123");
  await page.getByLabel("New password", { exact: true }).fill("a new password");
  await page.getByRole("button", { name: "Set new password" }).click();
  await expect(
    page.getByText("Your password is changed and every device is logged out."),
  ).toBeVisible();
  expect(body).toEqual({ token: "abc123", new_password: "a new password" });
});

test("delete account: asks for the password, then logs out", async ({
  page,
}) => {
  const account = {
    access_token: "tok",
    expires_in: 900,
    user: { id: "u1", email: "ada@example.com" },
  };
  let body: unknown = null;
  await page.route("**/auth/register", (route) =>
    route.fulfill({
      status: 201,
      contentType: "application/json",
      body: JSON.stringify(account),
    }),
  );
  await page.route("**/account/delete", (route) => {
    body = route.request().postDataJSON();
    return route.fulfill({ status: 204 });
  });
  await page.goto("/register");
  await page.getByLabel("Email").fill("ada@example.com");
  await page.getByLabel("Password").fill("correct horse");
  await page.getByRole("button", { name: "Create account" }).click();
  await expect(page).toHaveURL(/\/home$/);
  await page.getByRole("button", { name: "Account: ada@example.com" }).click();
  await page
    .getByRole("dialog", { name: "Account" })
    .getByRole("link", { name: "Delete account" })
    .click();
  await page.getByLabel("Password").fill("correct horse");
  await page.getByRole("button", { name: "Delete account" }).click();
  await expect(page).toHaveURL(/\/home$/);
  await page.getByRole("button", { name: "Account" }).click();
  await expect(
    page
      .getByRole("dialog", { name: "Account" })
      .getByRole("link", { name: "Log in" }),
  ).toBeVisible();
  expect(body).toEqual({ password: "correct horse" });
});
