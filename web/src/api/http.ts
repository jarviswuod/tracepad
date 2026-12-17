import { API_URL, ApiError, NetworkError, refreshAccessToken } from './auth'
import { expireSession, getAccessToken, hasSession } from './session'
/**
 * Renews the access token. A refused refresh ends the session. A network failure does
 * not: the user stays signed in and the caller sees the failure.
 */
async function renew(): Promise<boolean> {
  try {
    await refreshAccessToken()
    return true
  } catch (error) {
    if (error instanceof ApiError && error.status === 401) expireSession()
    if (error instanceof ApiError || error instanceof NetworkError) return false
    throw error
  }
}
async function request(path: string, init: RequestInit, token: string | null): Promise<Response> {
  const headers = new Headers(init.headers)
  if (token) headers.set('Authorization', `Bearer ${token}`)
  try {
    return await fetch(`${API_URL}${path}`, { ...init, headers, credentials: 'include' })
  } catch {
    throw new NetworkError()
  }
}
/**
 * `fetch` for endpoints that need the access token. A missing or expiring token is renewed
 * first. A 401 renews it once and repeats the request. The user sees none of this.
 */
export async function apiFetch(path: string, init: RequestInit = {}): Promise<Response> {
  let token = getAccessToken()
  if (token == null && hasSession()) {
    if (await renew()) token = getAccessToken()
  }
  const response = await request(path, init, token)
  if (response.status !== 401 || !hasSession()) return response
  if (!(await renew())) return response
  return request(path, init, getAccessToken())
}
