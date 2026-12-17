import { toApiError } from "./auth";
import { apiFetch } from "./http";

/**
 * Deletes the signed-in account after the server checks the password. The server marks the
 * account deleted, revokes every refresh token and clears this device's cookie.
 */
export async function deleteAccountRequest(password: string): Promise<void> {
  const response = await apiFetch("/account/delete", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ password }),
  });
  if (!response.ok) throw await toApiError(response);
}
