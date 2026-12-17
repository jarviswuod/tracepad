import { ApiError, toApiError } from "./auth";
import { apiFetch } from "./http";

/** The body of POST /push/subscriptions: the device and the browser's PushSubscription.toJSON(). */
export type PushSubscriptionBody = {
  device_id: string;
  endpoint: string;
  keys: { p256dh: string; auth: string };
};

/**
 * The server's VAPID public key, base64url. Null when the server has no keys, so it sends no
 * backup pushes (503 push_unavailable).
 */
export async function fetchVapidKey(): Promise<string | null> {
  const response = await apiFetch("/push/vapid-key");
  if (response.status === 503) return null;
  if (!response.ok) throw await toApiError(response);
  const body = (await response.json()) as { public_key?: unknown };
  if (typeof body.public_key !== "string" || body.public_key === "")
    throw new ApiError(500, "unknown", "Something went wrong.");
  return body.public_key;
}

/** Saves this browser's subscription for the device. Sending it again changes nothing. */
export async function savePushSubscription(
  body: PushSubscriptionBody,
): Promise<void> {
  const response = await apiFetch("/push/subscriptions", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });
  if (!response.ok) throw await toApiError(response);
}
