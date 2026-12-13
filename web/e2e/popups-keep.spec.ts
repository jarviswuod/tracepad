import { expect, test, type Page, type TestInfo } from '@playwright/test'

// Task 37.10: Keep's menus, pickers, dialogs, snackbar and history pages, in both themes.
const schemes = [
  { colorScheme: 'light' as const, accent: 'rgb(245, 165, 36)', action: 'rgb(245, 165, 36)', error: 'rgb(197, 34, 31)' },
  { colorScheme: 'dark' as const, accent: 'rgb(245, 165, 36)', action: 'rgb(138, 83, 0)', error: 'rgb(242, 139, 130)' },
]

for (const scheme of schemes) {
  test.describe(`pop-ups in ${scheme.colorScheme}`, () => {
    test.use({ colorScheme: scheme.colorScheme, viewport: { width: 1280, height: 800 } })

    test('More, the label picker and the color picker on a note; trash and Undo', async ({ page }, testInfo) => {
      test.setTimeout(90_000)
      await page.goto('/')
      await expect(page.locator('html')).toHaveAttribute('data-theme', scheme.colorScheme)
      await createNote(page, 'Errands', 'Post office')
      await page.getByRole('button', { name: 'Errands, Post office', exact: true }).click()
      const dialog = page.getByRole('dialog', { name: 'Note' })

      await dialog.getByRole('button', { name: 'More', exact: true }).click()
      const menu = dialog.getByRole('menu', { name: 'More' })
      expect((await menu.boundingBox())?.width ?? 0).toBeGreaterThanOrEqual(180)
      await expect(menu).toHaveCSS('border-radius', '4px')
      const items = menu.getByRole('menuitem')
      await expect(items.locator('svg')).toHaveCount(0)
      for (const item of await items.all()) {
        await expect(item).toHaveCSS('font-size', '14px')
        expect((await item.boundingBox())?.height ?? 0).toBeGreaterThanOrEqual(32)
      }
      await attachShot(page, testInfo, `${scheme.colorScheme}-more-menu`)

      await menu.getByRole('menuitem', { name: 'Change labels', exact: true }).click()
      const picker = dialog.getByRole('group', { name: 'Label note' })
      await picker.getByLabel('Enter label name').fill('Work')
      await picker.getByRole('button', { name: 'Create "Work"', exact: true }).click()
      await picker.getByLabel('Enter label name').fill('Home')
      expect(Math.round((await picker.boundingBox())?.width ?? 0)).toBe(225)
      await expect(picker.getByLabel('Enter label name')).toHaveCSS('font-size', '13px')
      await expect(picker.getByRole('button', { name: 'Create "Home"', exact: true })).toBeVisible()
      await picker.getByLabel('Enter label name').fill('')
      const row = picker.locator('.note-label-scroll label').first()
      expect((await row.boundingBox())?.height).toBe(32)
      expect((await row.getByRole('checkbox').boundingBox())?.width).toBe(18)
      await attachShot(page, testInfo, `${scheme.colorScheme}-label-picker`)
      await page.keyboard.press('Escape')
      await expect(picker).toHaveCount(0)

      await dialog.getByRole('button', { name: 'More', exact: true }).click()
      await dialog.getByRole('menuitem', { name: 'Colors', exact: true }).click()
      const colors = dialog.getByRole('group', { name: 'Colors' })
      await colors.getByRole('button', { name: 'Green color', exact: true }).click()
      const green = colors.getByRole('button', { name: 'Green color', exact: true })
      await expect(green).toHaveAttribute('aria-pressed', 'true')
      await expect(green).toHaveCSS('border-top-color', scheme.accent)
      await expect(green).toHaveAttribute('title', 'Green')
      const swatches = colors.getByRole('button')
      await expect(swatches).toHaveCount(6)
      const boxes = await Promise.all((await swatches.all()).map((swatch) => swatch.boundingBox()))
      for (const box of boxes) expect(box?.width).toBe(32)
      // One row, 4px apart.
      for (let i = 1; i < boxes.length; i += 1) {
        expect(boxes[i]?.y).toBe(boxes[0]?.y)
        expect(Math.round((boxes[i]?.x ?? 0) - (boxes[i - 1]?.x ?? 0) - 32)).toBe(4)
      }
      expect((await green.locator('svg').boundingBox())?.width).toBe(16)
      await colors.getByRole('button', { name: 'Red color', exact: true }).hover()
      await attachShot(page, testInfo, `${scheme.colorScheme}-color-picker`)
      await page.keyboard.press('Escape')
      await expect(colors).toHaveCount(0)

      await dialog.getByRole('button', { name: 'More', exact: true }).click()
      await dialog.getByRole('menuitem', { name: 'Delete note', exact: true }).click()
      const snackbar = page.getByRole('status').filter({ hasText: 'Note moved to trash' })
      await expect(snackbar).toBeVisible()
      const bar = await snackbar.boundingBox()
      expect(bar?.x).toBe(24)
      expect(Math.round(800 - (bar?.y ?? 0) - (bar?.height ?? 0))).toBe(24)
      expect(bar?.width ?? 0).toBeGreaterThanOrEqual(344)
      expect(bar?.height ?? 0).toBeGreaterThanOrEqual(48)
      const undo = snackbar.getByRole('button', { name: 'Undo', exact: true })
      await expect(undo).toHaveCSS('color', scheme.action)
      await expect(snackbar.getByRole('button')).toHaveCount(1)
      await attachShot(page, testInfo, `${scheme.colorScheme}-undo-snackbar`)
      await undo.click()
      await expect(snackbar).toHaveCount(0)
      await expect(page.getByRole('button', { name: /^Errands, Post office/ })).toBeVisible()
    })

    test('Edit labels, the confirm dialog, and history compare', async ({ page }, testInfo) => {
      test.setTimeout(90_000)
      await page.goto('/')
      const nav = page.getByRole('navigation', { name: 'Views' })
      await nav.getByRole('button', { name: 'Edit labels', exact: true }).click()
      const labels = page.getByRole('dialog', { name: 'Edit labels' })
      const create = labels.getByLabel('Create new label')
      for (const name of ['Work', 'Home']) {
        await create.fill(name)
        await create.press('Enter')
        await expect(labels.getByRole('button', { name, exact: true })).toBeVisible()
      }
      await expect(labels.getByRole('heading', { name: 'Edit labels' })).toHaveCSS('font-size', '16px')
      const row = labels.locator('.edit-label-row').first()
      expect((await row.boundingBox())?.height).toBe(44)
      await create.fill('Trips')
      await labels.getByRole('button', { name: 'Home', exact: true }).hover()
      await attachShot(page, testInfo, `${scheme.colorScheme}-edit-labels`)
      await row.hover()
      await row.getByRole('button', { name: /^Delete / }).click()
      const confirm = page.getByRole('dialog', { name: 'Delete label?' })
      expect((await confirm.boundingBox())?.width).toBe(420)
      await expect(confirm.getByRole('button', { name: 'Delete', exact: true })).toHaveCSS('color', scheme.error)
      await attachShot(page, testInfo, `${scheme.colorScheme}-confirm-dialog`)
      await confirm.getByRole('button', { name: 'Cancel', exact: true }).click()
      await expect(confirm).toHaveCount(0)
      await labels.getByRole('button', { name: 'Done', exact: true }).click()
      await expect(labels).toHaveCount(0)

      await page.getByRole('button', { name: 'Take a note' }).click()
      await page.getByLabel('Title').fill('Groceries')
      await page.getByLabel('Body').fill('alpha milk')
      await page.keyboard.press('Control+s')
      await page.getByLabel('Body').fill('beta milk bread')
      await page.keyboard.press('Control+s')
      await page.getByRole('button', { name: 'History', exact: true }).click()
      await expect(page).toHaveURL(/\/history\/[0-9a-f-]{36}$/)
      const list = page.getByRole('list', { name: 'History' })
      await expect(list.locator('.note-card')).toHaveCount(2)
      await expect(page.locator('.history-title')).toHaveCSS('font-size', '22px')
      await expect(list.locator('.history-when').first()).toHaveCSS('font-size', '12px')
      for (const box of await list.getByRole('checkbox').all()) await box.check()
      await page.mouse.move(0, 0)
      await attachShot(page, testInfo, `${scheme.colorScheme}-history`)
      await page.getByRole('button', { name: 'Compare', exact: true }).click()
      const older = page.getByRole('region', { name: 'Older version' })
      await expect(older).toHaveCSS('border-radius', '8px')
      await expect(page.locator('.diff-added').first()).toBeVisible()
      await expect(page.locator('.diff-removed').first()).toBeVisible()
      await attachShot(page, testInfo, `${scheme.colorScheme}-compare`)
    })
  })
}

async function createNote(page: Page, title: string, body: string) {
  await page.getByRole('button', { name: 'Take a note' }).click()
  await page.getByLabel('Title', { exact: true }).fill(title)
  await page.getByLabel('Body', { exact: true }).fill(body)
  await page.getByRole('heading', { name: 'Tracepad' }).click()
  await expect(page.getByRole('button', { name: new RegExp(`^${title},`) })).toBeVisible()
}

/** Saves a viewport screenshot in the test's output folder and attaches it to the report. */
async function attachShot(page: Page, testInfo: TestInfo, name: string) {
  const path = testInfo.outputPath(`${name}.png`)
  await page.screenshot({ path })
  await testInfo.attach(name, { path, contentType: 'image/png' })
}

