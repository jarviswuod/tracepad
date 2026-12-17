import type { IsoTimestamp } from './types'

/**
 * A draft from another device saved this recently counts as that device still typing.
 * Drafts save every 5 seconds while someone types, so a minute leaves room for slow syncs.
 */
export const DRAFT_EDITING_WINDOW_MS = 60_000

export type DraftPresence = 'editing' | 'unsaved'

/**
 * "Laptop is editing" while the other device's draft is fresh. Once it stops changing, the
 * draft never became a version there: "unsaved draft from Laptop".
 */
export function draftPresence(updatedAt: IsoTimestamp, now: number): DraftPresence {
  return now - Date.parse(updatedAt) <= DRAFT_EDITING_WINDOW_MS ? 'editing' : 'unsaved'
}

/** The line shown above another device's draft. A device this one has no name for is "Another device". */
export function draftHeading(presence: DraftPresence, deviceName: string | null): string {
  const name = deviceName ?? 'Another device'
  return presence === 'editing' ? `${name} is editing` : `Unsaved draft from ${name}`
}
