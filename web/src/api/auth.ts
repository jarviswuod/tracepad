import { setAccessToken } from "./session";
/** Where the server runs. Set VITE_API_URL to change it. */
export const API_URL: string =
  (import.meta.env.VITE_API_URL as string | undefined) ??
  "http://localhost:8080";
export type AuthUser = { id: string; email: string };
export type DeviceInfo = {
  device_id: string;
  device_name: string;
  platform: "web";
};
/**
 * The server answered with an error. `code` is one of the contract's error codes, and
 * `message` is the body's `detail`, the sentence the screens show.
 */
export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  /** Seconds from the Retry-After header, when the server sent one. */
  readonly retryAfter: number | null;
  constructor(
    status: number,
    code: string,
    message: string,
    retryAfter: number | null = null,
  ) {
    super(message);
    this.name = "ApiError";
    this.status = status;
    this.code = code;
    this.retryAfter = retryAfter;
  }
}
/** The request never got an answer: offline, or the server is down. */
export class NetworkError extends Error {
  constructor() {
    super("Can't reach Tracepad right now.");
    this.name = "NetworkError";
  }
}
async function send(path: string, init: RequestInit): Promise<Response> {
  try {
    return await fetch(`${API_URL}${path}`, {
      ...init,
      credentials: "include",
    });
  } catch {
    throw new NetworkError();
  }
}
export async function toApiError(response: Response): Promise<ApiError> {
  let code = "unknown";
  let message = "Something went wrong.";
  try {
    const body = (await response.json()) as {
      code?: unknown;
      detail?: unknown;
    };
    if (typeof body.code === "string") code = body.code;
    if (typeof body.detail === "string") message = body.detail;
  } catch {
    // A body that isn't JSON keeps the generic text.
  }
  const retry = Number(response.headers.get("Retry-After"));
  return new ApiError(
    response.status,
    code,
    message,
    Number.isFinite(retry) && retry > 0 ? retry : null,
  );
}
async function readSession(response: Response): Promise<AuthUser> {
  if (!response.ok) throw await toApiError(response);
  const body = (await response.json()) as {
    access_token: string;
    expires_in: number;
    user: AuthUser;
  };
  setAccessToken(body.access_token, body.expires_in);
  return body.user;
}
function jsonPost(body: unknown): RequestInit {
  return {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
  };
}
export async function registerAccount(
  input: DeviceInfo & { email: string; password: string },
): Promise<AuthUser> {
  return readSession(await send("/auth/register", jsonPost(input)));
}
export async function loginAccount(
  input: DeviceInfo & { email: string; password: string },
): Promise<AuthUser> {
  return readSession(await send("/auth/login", jsonPost(input)));
}
let inFlightRefresh: Promise<AuthUser> | null = null;
/**
 * Trades the refresh cookie for a new access token. Calls made while one is running share
 * it, because the server accepts each refresh token only once.
 */
export function refreshAccessToken(): Promise<AuthUser> {
  if (inFlightRefresh) return inFlightRefresh;
  const run = send("/auth/refresh", { method: "POST" }).then(readSession);
  inFlightRefresh = run;
  const clear = () => {
    if (inFlightRefresh === run) inFlightRefresh = null;
  };
  run.then(clear, clear);
  return run;
}
/** Asks the server to revoke this device's refresh token. Fails quietly when offline. */
export async function logoutAccount(): Promise<void> {
  try {
    await send("/auth/logout", { method: "POST" });
  } catch {
    // Offline: the device still logs out. The server token stays valid until it expires.
  }
}

/** Asks the server to email a reset link. It answers the same whether or not the email has an account. */
export async function requestPasswordReset(email: string): Promise<void> {
  const response = await send(
    "/auth/password-reset/request",
    jsonPost({ email }),
  );
  if (!response.ok) throw await toApiError(response);
}

/** Sets a new password with the token from the emailed link. The server then logs out every device. */
export async function confirmPasswordReset(
  token: string,
  newPassword: string,
): Promise<void> {
  const response = await send(
    "/auth/password-reset/confirm",
    jsonPost({ token, new_password: newPassword }),
  );
  if (!response.ok) throw await toApiError(response);
}
