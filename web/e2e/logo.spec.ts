import { expect, test } from '@playwright/test'

test('the Tracepad logo shows on Notes only, links to Notes, and needs no request', async ({ page }) => {
  const logoRequests: string[] = []
  page.on('request', (request) => {
    if (/logo|icon\.svg/i.test(request.url())) logoRequests.push(request.url())
  })
  await page.goto('/home')
  const heading = page.getByRole('heading', { level: 1 })
  const logo = heading.getByRole('link', { name: 'Tracepad', exact: true })
  await expect(logo).toBeVisible()
  await expect(heading).toHaveAccessibleName('Tracepad')

  const sizes = await logo.locator('svg').evaluateAll((svgs) =>
    svgs.map((svg) => {
      const box = svg.getBoundingClientRect()
      return { width: Math.round(box.width), height: Math.round(box.height) }
    }),
  )
  expect(sizes).toEqual([
    { width: 40, height: 40 },
    { width: 110, height: 22 },
  ])
  // The wordmark takes the title's text color.
  const colors = await logo.evaluate((link) => ({
    title: getComputedStyle(link.closest('h1')!).color,
    wordmark: getComputedStyle(link.querySelector('.logo-wordmark')!).color,
  }))
  expect(colors.wordmark).toBe(colors.title)
  expect(colors.title).toBe('rgb(60, 64, 67)')

  // A label page shows its name with no logo; Notes brings the logo back, and the logo goes to Notes.
  const nav = page.getByRole('navigation', { name: 'Views' })
  await nav.getByRole('button', { name: 'Edit labels', exact: true }).click()
  const dialog = page.getByRole('dialog', { name: 'Edit labels' })
  await dialog.getByLabel('Create new label').fill('Work')
  await dialog.getByLabel('Create new label').press('Enter')
  await dialog.getByRole('button', { name: 'Done', exact: true }).click()
  await nav.getByRole('button', { name: 'Work', exact: true }).click()
  await expect(page).toHaveURL(/\/label\/Work$/)
  await expect(heading).toHaveAccessibleName('Work')
  await expect(heading.locator('svg')).toHaveCount(0)
  await nav.getByRole('button', { name: 'Notes', exact: true }).click()
  await expect(page).toHaveURL(/\/home$/)
  await logo.click()
  await expect(page).toHaveURL(/\/home$/)
  await expect(logo).toBeVisible()

  expect(logoRequests).toEqual([])
})

test('the logo still shows offline after the first load', async ({ page, context }) => {
  test.setTimeout(60_000)
  await page.goto('/')
  await expect(page.getByRole('link', { name: 'Tracepad', exact: true })).toBeVisible()
  await page.waitForFunction(async () => {
    const registration = await navigator.serviceWorker.ready
    if (registration.active?.state !== 'activated') return false
    for (const name of await caches.keys()) {
      const keys = await (await caches.open(name)).keys()
      if (keys.some((request) => request.url.includes('/index.html'))) return true
    }
    return false
  })
  await context.setOffline(true)
  await page.reload()
  const logo = page.getByRole('heading', { level: 1 }).getByRole('link', { name: 'Tracepad', exact: true })
  await expect(logo).toBeVisible()
  await expect(logo.locator('svg.logo-mark')).toBeVisible()
  await expect(logo.locator('svg.logo-wordmark')).toBeVisible()
})

test('the account pages show the 48px mark 24px above the card', async ({ page }) => {
  for (const path of ['/login', '/register', '/forgot-password', '/reset-password?token=abc']) {
    await page.goto(path)
    const mark = page.locator('.auth-page > svg.auth-logo')
    await expect(mark).toBeVisible()
    const [markBox, formBox] = await Promise.all([mark.boundingBox(), page.locator('.auth-form').boundingBox()])
    expect(markBox?.width).toBe(48)
    expect(markBox?.height).toBe(48)
    expect(Math.round((formBox?.y ?? 0) - ((markBox?.y ?? 0) + 48))).toBe(24)
    const centers = [markBox!.x + 24, formBox!.x + formBox!.width / 2]
    expect(Math.abs(centers[0] - centers[1])).toBeLessThan(1)
  }
})
