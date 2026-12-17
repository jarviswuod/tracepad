/**
 * The access token lives only in this module's memory. It is never written to storage,
 * so a reload starts without one and asks the refresh cookie for a new one.
 */
let accessToken: string | null = null;
let expiresAtMs = 0;
let active = false;
const expiredListeners = new Set<() => void>();
/** Refresh a little early so a request does not leave with a token about to lapse. */
const EXPIRY_MARGIN_MS = 30_000;
export function setAccessToken(
  token: string,
  expiresInSeconds: number,
  nowMs: number = Date.now(),
): void {
  accessToken = token;
  expiresAtMs = nowMs + expiresInSeconds * 1000;
  active = true;
}
/** The token, or null when there is none or it is about to expire. */
export function getAccessToken(nowMs: number = Date.now()): string | null {
  if (accessToken == null || nowMs >= expiresAtMs - EXPIRY_MARGIN_MS)
    return null;
  return accessToken;
}
/** True once this tab has signed in or restored a session, until it logs out or the session ends. */
export function hasSession(): boolean {
  return active;
}
/** Marks this tab as signed in without a token yet. A reload does this for a stored login. */
export function markSession(): void {
  active = true;
}
/** Forgets the token and the session. Used by log out. */
export function endSession(): void {
  accessToken = null;
  expiresAtMs = 0;
  active = false;
}
/** The refresh token was refused. Forgets the token and tells the listeners to show "Please log in again." */
export function expireSession(): void {
  endSession();
  for (const listener of [...expiredListeners]) listener();
}
export function onSessionExpired(listener: () => void): () => void {
  expiredListeners.add(listener);
  return () => expiredListeners.delete(listener);
}
