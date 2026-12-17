import { expect, test, type Page } from '@playwright/test'

/** Task 37.4: the Settings gear's Theme choice. */

/** The header's children, by class name (or tag when there is none). */
function headerOrder(page: Page) {
  return page
    .locator('header.top-bar > *')
    .evaluateAll((nodes) => nodes.map((node) => (node.getAttribute('class') ?? node.tagName).split(' ')[0]))
}

async function chooseTheme(page: Page, name: 'System default' | 'Light' | 'Dark') {
  const gear = page.getByRole('button', { name: 'Settings', exact: true })
  await gear.click()
  const menu = page.getByRole('menu', { name: 'Settings' })
  await expect(menu).toBeVisible()
  await menu.getByRole('menuitemradio', { name, exact: true }).click()
  await expect(menu).toHaveCount(0)
  await expect(gear).toBeFocused()
}

/** The color of one screenshot pixel, read back through a canvas. */
async function pixel(page: Page, png: Buffer, x: number, y: number) {
  return page.evaluate(
    async ({ data, x, y }) => {
      const image = new Image()
      image.src = `data:image/png;base64,${data}`
      await image.decode()
      const canvas = document.createElement('canvas')
      canvas.width = image.width
      canvas.height = image.height
      const context = canvas.getContext('2d')!
      context.drawImage(image, 0, 0)
      const [r, g, b] = context.getImageData(x, y, 1, 1).data
      return `rgb(${r}, ${g}, ${b})`
    },
    { data: png.toString('base64'), x, y },
  )
}

test.describe('with the service worker off, so the app script can be held back', () => {
  test.use({ serviceWorkers: 'block', colorScheme: 'light' })

  test('Dark survives a reload with no light flash, before the app script runs', async ({ page }, testInfo) => {
    await page.goto('/')
    await chooseTheme(page, 'Dark')
    await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark')
    // Hold back every app script, so only the inline script in index.html can set the theme.
    await page.route('**/*.{js,tsx,ts}', (route) => route.abort())
    await page.reload({ waitUntil: 'domcontentloaded' })
    await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark')
    await expect(page.locator('body')).toHaveCSS('background-color', 'rgb(14, 22, 40)')
    const shot = await page.screenshot()
    await testInfo.attach('dark-at-domcontentloaded', { body: shot, contentType: 'image/png' })
    await page.unroute('**/*.{js,tsx,ts}')
    expect(await pixel(page, shot, 10, 10)).toBe('rgb(14, 22, 40)')
  })
})

test('records dark before the first stylesheet loads, and the browser bar follows', async ({ page }) => {
  await page.emulateMedia({ colorScheme: 'light' })
  await page.goto('/')
  await chooseTheme(page, 'Dark')
  await expect(page.locator('meta[name="theme-color"]')).toHaveCount(2)
  for (const meta of await page.locator('meta[name="theme-color"]').all()) {
    await expect(meta).toHaveAttribute('content', '#0E1628')
  }
  await page.addInitScript(() => {
    const seen: (string | undefined)[] = []
    ;(window as unknown as { themeAtFirstCss: typeof seen }).themeAtFirstCss = seen
    new MutationObserver((records, observer) => {
      for (const record of records) {
        for (const node of record.addedNodes) {
          if (node instanceof HTMLLinkElement || node instanceof HTMLStyleElement || node instanceof HTMLBodyElement) {
            seen.push(document.documentElement.dataset.theme)
            observer.disconnect()
            return
          }
        }
      }
    }).observe(document, { childList: true, subtree: true })
  })
  await page.reload()
  expect(await page.evaluate(() => (window as unknown as { themeAtFirstCss: string[] }).themeAtFirstCss)).toEqual(['dark'])
  await expect(page.locator('body')).toHaveCSS('background-color', 'rgb(14, 22, 40)')
  await chooseTheme(page, 'Light')
  for (const meta of await page.locator('meta[name="theme-color"]').all()) {
    await expect(meta).toHaveAttribute('content', '#FFFFFF')
  }
})

test('the menu sits under the gear, aligned to its right edge, styled as approved', async ({ page }) => {
  await page.goto('/')
  const gear = page.getByRole('button', { name: 'Settings', exact: true })
  await expect(gear).toHaveCSS('width', '48px')
  await expect(gear).toHaveCSS('height', '48px')
  await expect(gear).toHaveCSS('border-radius', '50%')
  await expect(gear.locator('svg')).toHaveCSS('width', '24px')
  // A guest has no sync status or Refresh, so Sort and the layout button follow the search box,
  // and the gear comes just before the account button (task 37.6).
  await expect(page.getByRole('button', { name: 'Account', exact: true })).toBeVisible()
  expect(await headerOrder(page)).toEqual([
    'main-menu',
    'H1',
    'search-row',
    'sort-menu',
    'icon-button',
    'settings-menu',
    'account-menu',
  ])
  await gear.click()
  const menu = page.getByRole('menu', { name: 'Settings' })
  const gearBox = (await gear.boundingBox())!
  const menuBox = (await menu.boundingBox())!
  expect(Math.abs(menuBox.x + menuBox.width - (gearBox.x + gearBox.width))).toBeLessThan(1)
  expect(menuBox.y).toBeGreaterThanOrEqual(gearBox.y + gearBox.height - 1)
  // Task 37.10: every menu is at least 180px.
  expect(menuBox.width).toBeGreaterThanOrEqual(180)
  await expect(menu).toHaveCSS('border-radius', '4px')
  await expect(menu).toHaveCSS('padding-top', '6px')
  await expect(menu).toHaveCSS('padding-bottom', '6px')
  await expect(menu).toHaveCSS('background-color', 'rgb(255, 255, 255)')
  const heading = menu.getByText('Theme', { exact: true })
  await expect(heading).toHaveCSS('font-size', '12px')
  await expect(heading).toHaveCSS('font-weight', '500')
  await expect(heading).toHaveCSS('padding', '8px 16px 4px')
  const system = menu.getByRole('menuitemradio', { name: 'System default' })
  // Task 37.10: 32px items padded 5px 16px; the left keeps room for the check.
  await expect(system).toHaveCSS('height', '32px')
  await expect(system).toHaveCSS('font-size', '14px')
  await expect(system).toHaveCSS('padding', '5px 16px 5px 48px')
  const check = system.locator('svg')
  await expect(check).toHaveCSS('width', '20px')
  const checkBox = (await check.boundingBox())!
  const systemBox = (await system.boundingBox())!
  expect(Math.round(checkBox.x - systemBox.x)).toBe(16)
  await expect(gear.locator('svg')).toHaveCSS('color', 'rgb(90, 100, 120)')
  await menu.getByRole('menuitemradio', { name: 'Dark' }).hover()
  await expect(menu.getByRole('menuitemradio', { name: 'Dark' })).toHaveCSS('background-color', 'rgba(20, 33, 61, 0.06)')
  await expect(menu.getByRole('menuitemradio', { name: 'Dark' })).toHaveCSS('color', 'rgb(8, 13, 24)')
  await page.keyboard.press('ArrowDown')
  await expect(menu.getByRole('menuitemradio', { name: 'Light' })).toBeFocused()
  await page.keyboard.press('Escape')
  await expect(menu).toHaveCount(0)
  await expect(gear).toBeFocused()
  await gear.hover()
  await expect(gear).toHaveCSS('background-color', 'rgba(20, 33, 61, 0.06)')
  await gear.click()
  await page.mouse.click(5, 400)
  await expect(menu).toHaveCount(0)
  await expect(gear).toBeFocused()
})

test.describe('browser prefers dark', () => {
  test.use({ colorScheme: 'dark' })

  test('choosing Light draws the page light, and System default goes back to dark', async ({ page }) => {
    await page.goto('/')
    await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark')
    await chooseTheme(page, 'Light')
    await expect(page.locator('body')).toHaveCSS('background-color', 'rgb(255, 255, 255)')
    await page.reload()
    await expect(page.locator('html')).toHaveAttribute('data-theme', 'light')
    await expect(page.locator('body')).toHaveCSS('background-color', 'rgb(255, 255, 255)')
    await chooseTheme(page, 'System default')
    await expect(page.locator('body')).toHaveCSS('background-color', 'rgb(14, 22, 40)')
  })
})

test('the choice stays after log out: it belongs to the browser', async ({ page }) => {
  await page.emulateMedia({ colorScheme: 'light' })
  const account = { access_token: 'tok', expires_in: 900, user: { id: 'u1', email: 'ada@example.com' } }
  await page.route('**/auth/register', (route) =>
    route.fulfill({ status: 201, contentType: 'application/json', body: JSON.stringify(account) }),
  )
  await page.route('**/auth/logout', (route) => route.fulfill({ status: 204 }))
  await page.goto('/register')
  await page.getByLabel('Email').fill('ada@example.com')
  await page.getByLabel('Password').fill('correct horse')
  await page.getByRole('button', { name: 'Create account' }).click()
  await expect(page).toHaveURL(/\/home$/)
  // Signed in: the sync status, Refresh, Sort, the layout button, the gear, then the account control.
  await expect(page.locator('.sync-status')).toBeVisible()
  const order = await headerOrder(page)
  expect(order.slice(-6)).toEqual(['sync-status', 'icon-button', 'sort-menu', 'icon-button', 'settings-menu', 'account-menu'])
  await chooseTheme(page, 'Dark')
  await page.getByRole('button', { name: 'Account: ada@example.com' }).click()
  await page.getByRole('dialog', { name: 'Account' }).getByRole('button', { name: 'Log out' }).click()
  await expect(page.getByRole('button', { name: 'Account', exact: true })).toBeVisible()
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark')
  expect(await page.evaluate(() => localStorage.getItem('tracepad.theme'))).toBe('dark')
  await page.reload()
  await expect(page.locator('body')).toHaveCSS('background-color', 'rgb(14, 22, 40)')
})
