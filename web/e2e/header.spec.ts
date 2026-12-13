import { expect, test, type Route } from '@playwright/test'
import { chooseSort, currentSort } from './boardHeader'

/** Task 37.5: Keep's header with the search box, Refresh, Sort and the layout button. */

test('the bar is 64px with a line under it, sticks to the top, and lifts once the page scrolls', async ({ page }) => {
  await page.goto('/')
  const bar = page.locator('header.top-bar')
  await expect(bar).toHaveCSS('height', '64px')
  await expect(bar).toHaveCSS('border-bottom-width', '1px')
  await expect(bar).toHaveCSS('position', 'sticky')
  await expect(bar).toHaveCSS('box-shadow', 'none')
  const box = page.getByRole('searchbox', { name: 'Search' }).locator('xpath=..')
  await expect(box).toHaveCSS('height', '48px')
  await expect(box).toHaveCSS('border-radius', '8px')
  for (const name of ['Sort', 'List view', 'Settings']) {
    const button = page.getByRole('button', { name, exact: true })
    await expect(button).toHaveCSS('width', '48px')
    await expect(button).toHaveCSS('border-radius', '50%')
    await expect(button.locator('svg')).toHaveCSS('width', '24px')
  }
  // A long board: the bar stays at the top of the page while it scrolls.
  await page.evaluate(() => {
    const filler = document.createElement('div')
    filler.style.height = '3000px'
    document.querySelector('main')!.appendChild(filler)
    window.scrollTo(0, 400)
  })
  await expect(bar).toHaveClass(/is-scrolled/)
  await expect(bar).not.toHaveCSS('box-shadow', 'none')
  expect((await bar.boundingBox())!.y).toBe(0)
})

test('types in the search box and clears it with X', async ({ page }) => {
  await page.goto('/home')
  await expect(page.getByRole('button', { name: 'Take a note' })).toBeEnabled()
  const search = page.getByRole('searchbox', { name: 'Search' })
  await expect(page.getByRole('button', { name: 'Clear search' })).toHaveCount(0)
  await search.fill('apples')
  await expect(page).toHaveURL(/\/home\?text=apples$/)
  await page.getByRole('button', { name: 'Clear search' }).click()
  await expect(search).toHaveValue('')
  await expect(search).toBeFocused()
  await expect(page).toHaveURL(/\/home$/)
  await expect(page.getByRole('button', { name: 'Clear search' })).toHaveCount(0)
})

test('switches to list and back with the one layout button', async ({ page }) => {
  await page.goto('/')
  const board = page.getByRole('list', { name: 'Board' })
  await expect(board).toHaveAttribute('data-layout', 'grid')
  await page.getByRole('button', { name: 'List view', exact: true }).click()
  await expect(board).toHaveAttribute('data-layout', 'list')
  await expect(page.getByRole('button', { name: 'List view', exact: true })).toHaveCount(0)
  await page.getByRole('button', { name: 'Grid view', exact: true }).click()
  await expect(board).toHaveAttribute('data-layout', 'grid')
})

test('keeps the chosen sort after a reload', async ({ page }) => {
  await page.goto('/')
  await expect.poll(() => currentSort(page)).toBe('edited')
  await chooseSort(page, 'created')
  await expect(page.getByRole('menu', { name: 'Sort' })).toHaveCount(0)
  await page.reload()
  await expect.poll(() => currentSort(page)).toBe('created')
})

test('signed in, Refresh spins while it syncs, then the synced icon shows', async ({ page }) => {
  const account = { access_token: 'tok', expires_in: 900, user: { id: 'u1', email: 'ada@example.com' } }
  let release: (() => void) | null = null
  let hold = false
  await page.route('**/auth/register', (route) =>
    route.fulfill({ status: 201, contentType: 'application/json', body: JSON.stringify(account) }),
  )
  await page.route('**/sync/push', (route) =>
    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({ accepted: [], rejected: [], conflicts: [] }),
    }),
  )
  await page.route('**/sync/pull**', async (route: Route) => {
    // Only the pull that Refresh starts waits, so the spinner can be seen.
    if (hold) {
      hold = false
      await new Promise<void>((done) => (release = done))
    }
    await route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({ changes: [], bookmark: 0, has_more: false }),
    })
  })
  await page.goto('/register')
  await page.getByLabel('Email').fill('ada@example.com')
  await page.getByLabel('Password').fill('correct horse')
  await page.getByRole('button', { name: 'Create account' }).click()
  await expect(page).toHaveURL(/\/home$/)
  const status = page.locator('.sync-status')
  await expect(status).toHaveAttribute('data-sync', 'synced')
  const refresh = page.getByRole('button', { name: 'Refresh', exact: true })
  await expect(refresh).toBeEnabled()
  await expect(refresh).toHaveAttribute('title', 'Refresh')
  await expect(status.locator('xpath=following-sibling::*[1]')).toHaveAttribute('aria-label', 'Refresh')
  hold = true
  await refresh.click()
  await expect(refresh).toHaveClass(/is-syncing/)
  await expect(refresh).toBeDisabled()
  await expect(refresh.locator('svg')).not.toHaveCSS('animation-name', 'none')
  await expect.poll(() => release !== null).toBe(true)
  release!()
  await expect(status).toHaveAttribute('data-sync', 'synced')
  await expect(refresh).not.toHaveClass(/is-syncing/)
  await expect(refresh).toBeEnabled()
})
