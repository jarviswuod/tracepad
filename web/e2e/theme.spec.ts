import { expect, test, type Locator, type Page, type TestInfo } from '@playwright/test'

/** Task 37.3: the page follows the browser's light or dark setting. */
const schemes = [
  { colorScheme: 'light' as const, bg: 'rgb(255, 255, 255)', text: 'rgb(8, 13, 24)', red: 'rgb(242, 139, 130)', raised: 'rgb(255, 255, 255)' },
  { colorScheme: 'dark' as const, bg: 'rgb(14, 22, 40)', text: 'rgb(247, 244, 236)', red: 'rgb(92, 43, 41)', raised: 'rgb(33, 37, 47)' },
]

for (const scheme of schemes) {
  test.describe(`${scheme.colorScheme} theme`, () => {
    test.use({ colorScheme: scheme.colorScheme })

    test(`paints the board, the open note and history in ${scheme.colorScheme}`, async ({ page }, testInfo) => {
      test.setTimeout(60_000)
      await page.goto('/')
      await expect(page.locator('html')).toHaveAttribute('data-theme', scheme.colorScheme)
      await expect(page.locator('body')).toHaveCSS('background-color', scheme.bg)

      await createNote(page, 'Plain', 'Default color')
      await createNote(page, 'Errands', 'Post office')
      const plain = page.getByRole('button', { name: 'Plain, Default color', exact: true })
      await expect(plain).toHaveCSS('color', scheme.text)
      await expect(plain.locator('.note-preview')).toHaveCSS('color', scheme.text)

      await page.getByRole('button', { name: 'Errands, Post office', exact: true }).click()
      const dialog = page.getByRole('dialog', { name: 'Note' })
      await expect(dialog).toHaveCSS('background-color', scheme.raised)
      await chooseMore(dialog, 'Colors')
      await dialog.getByRole('button', { name: 'Red color', exact: true }).click()
      await expect(dialog).toHaveCSS('background-color', scheme.red)
      await expect(dialog).toHaveCSS('color', scheme.text)
      await attachShot(page, testInfo, `${scheme.colorScheme}-modal`)

      await dialog.getByRole('button', { name: 'Close', exact: true }).click()
      const red = page.getByRole('button', { name: 'Errands, Post office', exact: true })
      await expect(red).toHaveCSS('background-color', scheme.red)
      await expect(red).toHaveCSS('border-top-color', scheme.red)
      // The stored color stays the light value in both themes.
      await expect(red).toHaveAttribute('data-color', '#f28b82')
      await page.mouse.move(0, 0)
      await attachShot(page, testInfo, `${scheme.colorScheme}-board`)

      await page.getByRole('button', { name: 'Take a note' }).click()
      await page.getByLabel('Title').fill('Draft')
      await page.getByLabel('Body').fill('Some words')
      await page.getByRole('button', { name: 'History' }).click()
      await expect(page).toHaveURL(/\/history\/[0-9a-f-]{36}$/)
      await expect(page.getByRole('list', { name: 'History' }).locator('.note-card')).toHaveCount(1)
      await expect(page.locator('body')).toHaveCSS('background-color', scheme.bg)
      await attachShot(page, testInfo, `${scheme.colorScheme}-history`)
    })
  })
}

test('switches live when the browser setting changes', async ({ page }) => {
  await page.emulateMedia({ colorScheme: 'light' })
  await page.goto('/')
  await expect(page.locator('body')).toHaveCSS('background-color', 'rgb(255, 255, 255)')
  await page.emulateMedia({ colorScheme: 'dark' })
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark')
  await expect(page.locator('body')).toHaveCSS('background-color', 'rgb(14, 22, 40)')
})

async function chooseMore(dialog: Locator, item: string) {
  const more = dialog.getByRole('button', { name: 'More', exact: true })
  if ((await more.getAttribute('aria-expanded')) === 'true') await more.click()
  await more.click()
  await dialog.getByRole('menuitem', { name: item, exact: true }).click()
}

async function createNote(page: Page, title: string, body: string) {
  await page.getByRole('button', { name: 'Take a note' }).click()
  await page.getByLabel('Title').fill(title)
  await page.getByLabel('Body').fill(body)
  await page.getByRole('heading', { name: 'Tracepad' }).click()
  await expect(page.getByRole('button', { name: `${title}, ${body}`, exact: true })).toBeVisible()
  await expect(page.getByLabel('Title')).toHaveCount(0)
}

/** Saves a full-page screenshot in the test's output folder and attaches it to the report. */
async function attachShot(page: Page, testInfo: TestInfo, name: string) {
  const path = testInfo.outputPath(`${name}.png`)
  await page.screenshot({ path, fullPage: true })
  await testInfo.attach(name, { path, contentType: 'image/png' })
}
