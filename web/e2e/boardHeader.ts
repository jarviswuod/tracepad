import type { Page } from '@playwright/test'

/** The header's Sort menu (task 37.5), by the value the old select used. */
const SORT_NAMES = {
  edited: 'Recently edited',
  created: 'Newest created',
  custom: 'Custom',
} as const

export type BoardSortValue = keyof typeof SORT_NAMES

/** Opens the header's Sort menu and picks an order. The menu closes on its own. */
export async function chooseSort(page: Page, sort: BoardSortValue) {
  await page.getByRole('button', { name: 'Sort', exact: true }).click()
  await page
    .getByRole('menu', { name: 'Sort' })
    .getByRole('menuitemradio', { name: SORT_NAMES[sort], exact: true })
    .click()
}

/** The checked order in the header's Sort menu. Opens the menu to read it, then closes it with Esc. */
export async function currentSort(page: Page): Promise<BoardSortValue | null> {
  await page.getByRole('button', { name: 'Sort', exact: true }).click()
  const menu = page.getByRole('menu', { name: 'Sort' })
  const checked = await menu.locator('[role="menuitemradio"][aria-checked="true"]').allTextContents()
  await page.keyboard.press('Escape')
  await menu.waitFor({ state: 'detached' })
  const entry = Object.entries(SORT_NAMES).find(([, name]) => checked.length === 1 && checked[0] === name)
  return entry ? (entry[0] as BoardSortValue) : null
}
