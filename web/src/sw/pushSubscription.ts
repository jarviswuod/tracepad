// Signs this browser up for the server's backup reminder push. The local timer stays primary.

/** The parts of PushManager this uses. */
export type PushManagerLike = {
  getSubscription(): Promise<PushSubscriptionLike | null>
  subscribe(options: { userVisibleOnly: true; applicationServerKey: Uint8Array<ArrayBuffer> }): Promise<PushSubscriptionLike>
}

export type PushSubscriptionLike = {
  options?: { applicationServerKey?: ArrayBuffer | null }
  toJSON(): { endpoint?: string; keys?: Record<string, string> }
  unsubscribe(): Promise<boolean>
}

export type SubscribeResult = 'saved' | 'unavailable'

/** base64url (with or without padding) to bytes, as pushManager.subscribe wants the key. */
export function base64UrlToBytes(value: string): Uint8Array<ArrayBuffer> {
  const base64 = value.replace(/-/g, '+').replace(/_/g, '/')
  const padded = base64 + '='.repeat((4 - (base64.length % 4)) % 4)
  const raw = atob(padded)
  const bytes = new Uint8Array(new ArrayBuffer(raw.length))
  for (let i = 0; i < raw.length; i++) bytes[i] = raw.charCodeAt(i)
  return bytes
}

function sameBytes(a: ArrayBuffer | null | undefined, b: Uint8Array): boolean {
  if (!a) return false
  const left = new Uint8Array(a)
  if (left.length !== b.length) return false
  return left.every((value, i) => value === b[i])
}

/**
 * Subscribes with the server's VAPID key, or reuses this browser's subscription when it was made
 * with that key, and sends it to the server for this device. A subscription made with another key
 * (the server's keys changed) is dropped and made again. 'unavailable' when the server sends no pushes.
 */
export async function subscribeToPush(deps: {
  pushManager: PushManagerLike
  deviceId: string
  fetchKey: () => Promise<string | null>
  save: (body: { device_id: string; endpoint: string; keys: { p256dh: string; auth: string } }) => Promise<void>
}): Promise<SubscribeResult> {
  const key = await deps.fetchKey()
  if (key == null) return 'unavailable'
  const applicationServerKey = base64UrlToBytes(key)
  let subscription = await deps.pushManager.getSubscription()
  if (subscription && !sameBytes(subscription.options?.applicationServerKey, applicationServerKey)) {
    await subscription.unsubscribe()
    subscription = null
  }
  subscription ??= await deps.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey })
  const json = subscription.toJSON()
  const p256dh = json.keys?.p256dh
  const auth = json.keys?.auth
  if (!json.endpoint || !p256dh || !auth) throw new Error('The browser gave an incomplete push subscription.')
  await deps.save({ device_id: deps.deviceId, endpoint: json.endpoint, keys: { p256dh, auth } })
  return 'saved'
}

/** This browser's push manager, once the app-shell worker is active. Null in dev or without push support. */
export async function readyPushManager(): Promise<PushManagerLike | null> {
  if (!import.meta.env.PROD || !('serviceWorker' in navigator) || typeof PushManager === 'undefined') return null
  try {
    const registration = await navigator.serviceWorker.ready
    return registration.pushManager as unknown as PushManagerLike
  } catch {
    return null
  }
}

/**
 * On log out: the browser stops taking pushes for the account that left. The server drops its row
 * the next time the push service answers that the subscription is gone.
 */
export async function dropPushSubscription(): Promise<void> {
  if (!('serviceWorker' in navigator) || typeof PushManager === 'undefined') return
  try {
    const registration = await navigator.serviceWorker.getRegistration()
    const subscription = await registration?.pushManager.getSubscription()
    await subscription?.unsubscribe()
  } catch {
    // Nothing to drop, or the browser refused. The wiped device shows nothing for a push either way.
  }
}
