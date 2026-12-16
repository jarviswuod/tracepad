import { expect, test, type Page } from '@playwright/test'

/** Task 37.11: the header and side list at narrow, medium and wide. */

const SIZES = [
  { width: 360, height: 740 },
  { width: 768, height: 1024 },
  { width: 1280, height: 800 },
  { width: 1920, height: 1080 },
] as const

async function createNote(page: Page, title: string, body: string) {
  await page.getByRole('button', { name: 'Take a note' }).click()
  await page.getByLabel('Title', { exact: true }).fill(title)
  await page.getByLabel('Body', { exact: true }).fill(body)
  await page.getByRole('heading', { level: 1 }).click()
  await expect(page.getByRole('button', { name: `${title}, ${body}`, exact: true })).toBeVisible()
}

/** Signs up against a stubbed server, so the sync icon and Refresh sit in the bar too. */
async function signIn(page: Page) {
  const account = { access_token: 'tok', expires_in: 900, user: { id: 'u1', email: 'ada@example.com' } }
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
  await page.route('**/sync/pull**', (route) =>
    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({ changes: [], bookmark: 0, has_more: false }),
    }),
  )
  await page.goto('/register')
  await page.getByLabel('Email').fill('ada@example.com')
  await page.getByLabel('Password').fill('correct horse')
  await page.getByRole('button', { name: 'Create account' }).click()
  await expect(page).toHaveURL(/\/home$/)
  // A guest's notes stay queued here ("2 waiting"), which is the widest the icon gets.
  await expect(page.locator('.sync-status')).toBeVisible()
}

/**
 * The bar doesn't scroll sideways, and every control in it sits inside it on one line
 * without touching another. The search box and its switch count as separate controls.
 */
async function expectBarFits(page: Page) {
  const result = await page.evaluate(() => {
    const bar = document.querySelector<HTMLElement>('header.top-bar')!
    const barBox = bar.getBoundingClientRect()
    const parts: { name: string; box: DOMRect }[] = []
    for (const child of Array.from(bar.children) as HTMLElement[]) {
      const pieces = child.matches('.search-row') ? (Array.from(child.children) as HTMLElement[]) : [child]
      for (const piece of pieces) {
        const box = piece.getBoundingClientRect()
        if (box.width === 0 || box.height === 0) continue
        parts.push({ name: piece.className || piece.tagName, box })
      }
    }
    const problems: string[] = []
    for (const { name, box } of parts) {
      if (box.left < barBox.left - 0.5 || box.right > barBox.right + 0.5) problems.push(`${name} leaves the bar`)
      if (box.top < barBox.top - 0.5 || box.bottom > barBox.bottom + 0.5) problems.push(`${name} wraps`)
    }
    for (let i = 0; i < parts.length; i += 1) {
      for (let j = i + 1; j < parts.length; j += 1) {
        const a = parts[i].box
        const b = parts[j].box
        const overlap = Math.min(a.right, b.right) - Math.max(a.left, b.left)
        const vertical = Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top)
        if (overlap > 0.5 && vertical > 0.5) problems.push(`${parts[i].name} overlaps ${parts[j].name}`)
      }
    }
    // The h1's logo or name stays inside the h1 (a long name ellipsizes).
    const h1 = bar.querySelector('h1')
    const inner = h1?.firstElementChild
    if (h1 && inner) {
      const outer = h1.getBoundingClientRect()
      if (inner.getBoundingClientRect().right > outer.right + 0.5) problems.push('the h1 content overflows')
    }
    return {
      problems,
      scroll: bar.scrollWidth,
      client: bar.clientWidth,
      page: document.documentElement.scrollWidth,
      viewport: window.innerWidth,
    }
  })
  expect(result.problems).toEqual([])
  expect(result.scroll).toBe(result.client)
  expect(result.page).toBe(result.viewport)
}

/** Saves a screenshot in the test's output folder and attaches it to the report. */
async function shot(page: Page, name: string) {
  const path = test.info().outputPath(`${name}.png`)
  await page.screenshot({ path })
  await test.info().attach(name, { path, contentType: 'image/png' })
}

async function screenshots(page: Page, name: string) {
  for (const colorScheme of ['light', 'dark'] as const) {
    await page.emulateMedia({ colorScheme })
    await page.evaluate((scheme) => localStorage.setItem('tracepad.theme', scheme), colorScheme)
    await page.reload()
    await expect(page.locator('header.top-bar')).toBeVisible()
    await expect(page.locator('html')).toHaveAttribute('data-theme', colorScheme)
    await shot(page, `${name}-${colorScheme}`)
  }
  await page.evaluate(() => localStorage.removeItem('tracepad.theme'))
  await page.emulateMedia({ colorScheme: 'light' })
}

for (const size of SIZES) {
  test.describe(`${size.width}×${size.height}`, () => {
    test.use({ viewport: size })

    test('the header fits on Notes and on a long page name, as a guest and signed in', async ({ page }) => {
      await page.goto('/')
      await expect(page.getByRole('button', { name: 'Take a note' })).toBeEnabled()
      await expectBarFits(page)
      await createNote(page, 'Apple pie', 'Crust')
      await screenshots(page, `notes-${size.width}`)

      await signIn(page)
      await expectBarFits(page)
      await page.goto('/label/A%20rather%20long%20label%20name%20for%20the%20bar')
      await expect(page.getByRole('heading', { level: 1 })).toHaveAccessibleName(/A rather long label/)
      await expectBarFits(page)
      await page.goto('/archive')
      await expectBarFits(page)
      await page.goto('/home')
      await expect(page.locator('.sync-status')).toBeVisible()
      await screenshots(page, `signed-in-${size.width}`)
    })

    test('the side list starts in its layout for this width', async ({ page }) => {
      await page.goto('/')
      const nav = page.getByRole('navigation', { name: 'Views', includeHidden: true })
      const menu = page.getByRole('button', { name: 'Main menu', exact: true })
      if (size.width < 600) {
        await expect(nav).toHaveClass(/is-drawer/)
        await expect(nav).not.toBeVisible()
        await expect(menu).toHaveAttribute('aria-expanded', 'false')
      } else if (size.width < 1024) {
        await expect(nav).toHaveClass(/is-collapsed/)
        await expect(nav).toHaveCSS('width', '80px')
        await expect(menu).toHaveAttribute('aria-expanded', 'false')
      } else {
        await expect(nav).not.toHaveClass(/is-collapsed/)
        await expect(nav).toHaveCSS('width', '280px')
        await expect(menu).toHaveAttribute('aria-expanded', 'true')
      }
    })
  })
}

test.describe('360×740 narrow', () => {
  test.use({ viewport: { width: 360, height: 740 } })

  test('a 56px bar with the logo mark, the Search icon and More options', async ({ page }) => {
    await page.goto('/')
    const bar = page.locator('header.top-bar')
    await expect(bar).toHaveCSS('height', '56px')
    await expect(bar).toHaveCSS('padding', '4px')
    const heading = page.getByRole('heading', { level: 1 })
    await expect(heading.locator('svg')).toHaveCount(1)
    await expect(heading.locator('svg.logo-mark')).toHaveCSS('width', '32px')
    for (const name of ['Main menu', 'Search', 'More options']) {
      await expect(bar.getByRole('button', { name, exact: true })).toHaveCSS('width', '48px')
    }
    await expect(page.getByRole('searchbox')).toHaveCount(0)
    await page.goto('/archive')
    const title = heading.locator('.top-bar-title')
    await expect(title).toHaveCSS('font-size', '18px')
    await expect(title).toHaveCSS('font-weight', '400')
    await expect(title).toHaveCSS('text-overflow', 'ellipsis')
  })

  test('searches from the icon, finds a note, and closing the row drops the search words', async ({ page }) => {
    await page.goto('/')
    await createNote(page, 'Apple pie', 'Crust')
    await createNote(page, 'Pear tart', 'Sweet')
    await page.getByRole('button', { name: 'Search', exact: true }).click()
    const bar = page.locator('header.top-bar')
    await expect(bar).toHaveClass(/is-searching/)
    const input = page.getByRole('searchbox', { name: 'Search' })
    await expect(input).toBeFocused()
    await expect(input).toHaveCSS('font-size', '16px')
    await expect(page.getByRole('button', { name: 'Main menu' })).toHaveCount(0)
    const archived = page.locator('.search-archived-row')
    await expect(archived).toHaveCSS('height', '48px')
    await expect(archived.getByRole('switch', { name: 'Include archived' })).toBeVisible()
    await input.fill('apple')
    await expect(page).toHaveURL(/\/home\?text=apple$/)
    await expect(page.getByRole('button', { name: 'Apple pie, Crust', exact: true })).toBeVisible()
    await expect(page.getByRole('button', { name: 'Pear tart, Sweet', exact: true })).toHaveCount(0)
    await shot(page, 'search-row-360')

    // A reload keeps the row open with the words.
    await page.reload()
    await expect(bar).toHaveClass(/is-searching/)
    await expect(page.getByRole('searchbox', { name: 'Search' })).toHaveValue('apple')

    await page.getByRole('button', { name: 'Close search', exact: true }).click()
    await expect(page).toHaveURL(/\/home$/)
    await expect(bar).not.toHaveClass(/is-searching/)
    await expect(page.getByRole('button', { name: 'Search', exact: true })).toBeFocused()
    await expect(page.getByRole('button', { name: 'Pear tart, Sweet', exact: true })).toBeVisible()

    await page.getByRole('button', { name: 'Search', exact: true }).click()
    await page.getByRole('searchbox', { name: 'Search' }).fill('pear')
    await page.keyboard.press('Escape')
    await expect(page).toHaveURL(/\/home$/)
    await expect(bar).not.toHaveClass(/is-searching/)
  })

  test('the drawer opens over a scrim, holds focus, and choosing Archive closes it', async ({ page }) => {
    await page.goto('/')
    const menu = page.getByRole('button', { name: 'Main menu', exact: true })
    const nav = page.getByRole('navigation', { name: 'Views' })
    await menu.click()
    await expect(menu).toHaveAttribute('aria-expanded', 'true')
    await expect(nav).toBeVisible()
    await expect(nav).toHaveCSS('position', 'fixed')
    await expect(nav).toHaveCSS('width', '280px')
    await expect(nav).toHaveCSS('transition-duration', '0.2s')
    await expect(page.getByTestId('side-scrim')).toBeVisible()
    await expect(nav.getByRole('img', { name: 'Tracepad' })).toHaveCSS('padding', '16px 24px')
    await expect(nav.getByRole('button', { name: 'Notes', exact: true })).toBeFocused()
    await expect(nav.getByRole('button', { name: 'Archive', exact: true })).toHaveCSS('height', '48px')
    await expect.poll(() => page.evaluate(() => getComputedStyle(document.documentElement).overflow)).toBe('hidden')
    // Wait for the slide, then the drawer's left edge is the page's.
    await expect.poll(async () => (await nav.boundingBox())?.x).toBe(0)
    await shot(page, 'drawer-360')

    // Tab from the last row comes back to the first.
    await nav.getByRole('button', { name: 'Trash', exact: true }).focus()
    await page.keyboard.press('Tab')
    await expect(nav.getByRole('button', { name: 'Notes', exact: true })).toBeFocused()

    await page.keyboard.press('Escape')
    await expect(menu).toHaveAttribute('aria-expanded', 'false')
    await expect(menu).toBeFocused()
    await expect(page.getByTestId('side-scrim')).toHaveCount(0)

    await menu.click()
    await page.getByTestId('side-scrim').click({ position: { x: 340, y: 400 } })
    await expect(menu).toHaveAttribute('aria-expanded', 'false')

    await menu.click()
    await nav.getByRole('button', { name: 'Archive', exact: true }).click()
    await expect(page).toHaveURL(/\/archive$/)
    await expect(page.getByRole('heading', { level: 1 })).toHaveAccessibleName('Archive')
    await expect(menu).toHaveAttribute('aria-expanded', 'false')
    await expect(page.getByTestId('side-scrim')).toHaveCount(0)
  })

  test('More options holds Sort, Layout and Theme', async ({ page }) => {
    await page.goto('/')
    await page.getByRole('button', { name: 'More options', exact: true }).click()
    const menu = page.getByRole('menu', { name: 'More options' })
    await expect(menu.locator('.settings-heading')).toHaveText(['Sort', 'Layout', 'Theme'])
    await shot(page, 'more-options-360')
    await menu.getByRole('menuitemradio', { name: 'List', exact: true }).click()
    await expect(page.getByRole('list', { name: 'Board' })).toHaveAttribute('data-layout', 'list')
    await page.getByRole('button', { name: 'More options', exact: true }).click()
    await menu.getByRole('menuitemradio', { name: 'Dark', exact: true }).click()
    await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark')
  })

  test('nothing in the bar overlaps or wraps at 320px, signed in', async ({ page }) => {
    await page.setViewportSize({ width: 320, height: 640 })
    await signIn(page)
    await expectBarFits(page)
    await page.goto('/label/A%20rather%20long%20label%20name%20for%20the%20bar')
    await expectBarFits(page)
    await page.getByRole('button', { name: 'Search', exact: true }).click()
    await expectBarFits(page)
  })
})

test.describe('768×1024 medium', () => {
  test.use({ viewport: { width: 768, height: 1024 } })

  test('the rail shows and peeks on hover; the h1 fits its content and a name stops at 160px', async ({ page }) => {
    await page.goto('/')
    const nav = page.getByRole('navigation', { name: 'Views' })
    await expect(nav).toHaveClass(/is-collapsed/)
    await nav.hover()
    await expect(nav).toHaveClass(/is-peeking/)
    await expect(nav.locator('.side-links')).toHaveCSS('width', '280px')
    await page.mouse.move(700, 600)
    await expect(nav).not.toHaveClass(/is-peeking/)
    const h1 = page.getByRole('heading', { level: 1 })
    const brand = await h1.locator('.brand-link').boundingBox()
    const heading = await h1.boundingBox()
    expect(Math.abs((heading?.width ?? 0) - (brand?.width ?? 0) - 4)).toBeLessThanOrEqual(1)
    await expect(page.locator('header.top-bar')).toHaveClass(/is-compact/)
    await expect(page.getByRole('searchbox')).toHaveCount(0)
    await page.goto('/label/A%20rather%20long%20label%20name%20for%20the%20bar')
    await expect(h1.locator('.top-bar-title')).toHaveCSS('max-width', '160px')
  })

  test('the compact search row opens from the icon and keeps the 64px bar', async ({ page }) => {
    await page.goto('/')
    await page.getByRole('button', { name: 'Search', exact: true }).click()
    await expect(page.locator('.search-row.is-open')).toHaveCSS('height', '64px')
    await expect(page.getByRole('searchbox', { name: 'Search' })).toBeFocused()
    await expect(page.getByRole('switch', { name: 'Include archived' })).toBeVisible()
    await expectBarFits(page)
    await page.keyboard.press('Escape')
    await expect(page.locator('header.top-bar')).not.toHaveClass(/is-searching/)
  })

  test('the menu button opens the list, and it stays open after a reload in this tab', async ({ page }) => {
    await page.goto('/')
    const nav = page.getByRole('navigation', { name: 'Views' })
    await page.getByRole('button', { name: 'Main menu', exact: true }).click()
    await expect(nav).not.toHaveClass(/is-collapsed/)
    await page.reload()
    await expect(nav).not.toHaveClass(/is-collapsed/)
  })
})

test.describe('every width between the layouts', () => {
  // The full header starts at 960px (FULL_HEADER_MIN_PX); 664 and 828 are the owner's screenshots.
  const widths = [600, 664, 768, 828, 959, 960, 971, 1023, 1024]

  test('the bar fits signed in, and the label uses the app font', async ({ page }) => {
    test.setTimeout(60_000)
    await page.setViewportSize({ width: 1280, height: 800 })
    await signIn(page)
    for (const width of widths) {
      await page.setViewportSize({ width, height: 800 })
      const bar = page.locator('header.top-bar')
      if (width < 960) await expect(bar).toHaveClass(/is-compact/)
      else await expect(bar).not.toHaveClass(/is-compact/)
      await expectBarFits(page)
      // The account button ends the bar at its right padding.
      const account = await page.locator('header.top-bar .account-menu').boundingBox()
      expect(Math.abs((account?.x ?? 0) + (account?.width ?? 0) - (width - 8))).toBeLessThanOrEqual(1)
      if (width >= 960) {
        const font = await page.locator('.search-row label').evaluate((el) => getComputedStyle(el).fontFamily)
        const app = await page.locator('.search-box input').evaluate((el) => getComputedStyle(el).fontFamily)
        expect(font).toBe(app)
      }
    }
  })
})

test.describe('1280×800 wide', () => {
  test.use({ viewport: { width: 1280, height: 800 } })

  test('the list is open, and shrinking to 360 keeps the page and the search words', async ({ page }) => {
    await page.goto('/archive')
    const nav = page.getByRole('navigation', { name: 'Views', includeHidden: true })
    await expect(nav).not.toHaveClass(/is-collapsed/)
    await expect(nav).toHaveCSS('width', '280px')
    await page.getByRole('searchbox', { name: 'Search' }).fill('apple')
    await expect(page).toHaveURL(/\/archive\?text=apple$/)
    await page.setViewportSize({ width: 360, height: 740 })
    await expect(page.locator('header.top-bar')).toHaveClass(/is-searching/)
    await expect(page.getByRole('searchbox', { name: 'Search' })).toHaveValue('apple')
    await expect(page).toHaveURL(/\/archive\?text=apple$/)
    await page.getByRole('button', { name: 'Close search', exact: true }).click()
    await expect(page.getByRole('heading', { level: 1 })).toHaveAccessibleName('Archive')
    await page.getByRole('button', { name: 'Search', exact: true }).click()
    await page.getByRole('searchbox', { name: 'Search' }).fill('pear')
    await page.setViewportSize({ width: 1280, height: 800 })
    await expect(page.getByRole('searchbox', { name: 'Search' })).toHaveValue('pear')
    await expect(page).toHaveURL(/\/archive\?text=pear$/)
    await expect(nav).not.toHaveClass(/is-collapsed/)
  })
})
