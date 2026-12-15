import { expect, test, type Page } from '@playwright/test'

test('opens a card in a modal without moving the board, and Esc saves the edit', async ({ page }) => {
  test.setTimeout(90_000)
  await page.setViewportSize({ width: 1280, height: 400 })
  await page.goto('/')
  for (const name of ['One', 'Two', 'Three', 'Four', 'Five', 'Six']) {
    await createNote(page, name, `${name} body`)
  }
  await page.evaluate(() => window.scrollTo(0, 60))
  const three = page.getByRole('button', { name: 'Three, Three body', exact: true })
  await three.scrollIntoViewIfNeeded()
  const scrollBefore = await page.evaluate(() => window.scrollY)
  expect(scrollBefore).toBeGreaterThan(0)
  const before = await cardBoxes(page)

  await three.click()
  const dialog = page.getByRole('dialog', { name: 'Note' })
  await expect(dialog).toBeVisible()
  await expect(dialog).toHaveAttribute('aria-modal', 'true')
  await expect(dialog.getByLabel('Title', { exact: true })).toBeFocused()
  await expect(three).toBeHidden()

  expect(await cardBoxes(page)).toEqual(before)
  expect(await page.evaluate(() => window.scrollY)).toBe(scrollBefore)
  await page.mouse.wheel(0, 400)
  expect(await page.evaluate(() => window.scrollY)).toBe(scrollBefore)

  const width = (await dialog.boundingBox())?.width ?? 0
  expect(Math.abs(width - 600)).toBeLessThanOrEqual(1)

  await dialog.getByLabel('Body', { exact: true }).fill('Three body, edited')
  await page.keyboard.press('Escape')
  await expect(dialog).toHaveCount(0)
  const card = page.getByRole('button', { name: 'Three, Three body, edited', exact: true })
  await expect(card).toBeVisible()
  await expect(card).toBeFocused()
})

test('fills the width minus margins at medium, and the whole screen when narrow', async ({ page }) => {
  // 600px is the narrowest medium width (task 37.11): the 600px card is 100vw minus 32px there.
  await page.setViewportSize({ width: 600, height: 700 })
  await page.goto('/')
  await createNote(page, 'Narrow', 'Phone')
  await page.getByRole('button', { name: 'Narrow, Phone', exact: true }).click()
  const box = await page.getByRole('dialog', { name: 'Note' }).boundingBox()
  expect(box).not.toBeNull()
  expect(Math.abs((box?.width ?? 0) - 568)).toBeLessThanOrEqual(1)
  expect(Math.abs((box?.x ?? 0) - 16)).toBeLessThanOrEqual(1)

  await page.getByTestId('note-modal-backdrop').click({ position: { x: 5, y: 5 } })
  await expect(page.getByRole('dialog')).toHaveCount(0)

  // Task 37.12: under 600px the open note fills the screen, with no backdrop gap; Close leaves it.
  await page.setViewportSize({ width: 375, height: 700 })
  await page.getByRole('button', { name: 'Narrow, Phone', exact: true }).click()
  const dialog = page.getByRole('dialog', { name: 'Note' })
  expect(await dialog.boundingBox()).toEqual({ x: 0, y: 0, width: 375, height: 700 })
  await dialog.getByRole('button', { name: 'Close', exact: true }).click()
  await expect(page.getByRole('dialog')).toHaveCount(0)
})

test('opens an old version and a trashed note in the modal', async ({ page }) => {
  test.setTimeout(90_000)
  await page.goto('/')
  await createNote(page, 'Alpha', 'Apples')
  await page.getByRole('button', { name: 'Alpha, Apples', exact: true }).click()
  const open = page.getByRole('dialog', { name: 'Note' })
  await open.getByRole('button', { name: 'More', exact: true }).click()
  await open.getByRole('menuitem', { name: 'Version history', exact: true }).click()

  await page.getByRole('list', { name: 'History' }).getByRole('button', { name: 'Alpha, Apples', exact: true }).click()
  const version = page.getByRole('dialog', { name: 'Version' })
  await expect(version).toBeVisible()
  await expect(version.getByRole('article', { name: 'Old version' })).toContainText('Apples')
  await expect(page.getByRole('heading', { name: 'Alpha', exact: true })).toBeVisible()
  await version.getByRole('button', { name: 'Close', exact: true }).click()
  await expect(version).toHaveCount(0)

  await page.getByRole('button', { name: 'Back to note', exact: true }).click()
  const note = page.getByRole('dialog', { name: 'Note' })
  await note.getByRole('button', { name: 'More', exact: true }).click()
  await note.getByRole('menuitem', { name: 'Delete note', exact: true }).click()
  await expect(note).toHaveCount(0)
  await page.getByRole('navigation', { name: 'Views' }).getByRole('button', { name: 'Trash', exact: true }).click()
  await page.getByRole('button', { name: 'Alpha, Apples', exact: true }).click()
  await expect(note).toBeVisible()
  await expect(note.getByLabel('Title')).toHaveValue('Alpha')
  await page.keyboard.press('Escape')
  await expect(note).toHaveCount(0)
  await expect(page.getByRole('button', { name: 'Alpha, Apples', exact: true })).toBeVisible()
})

test('a long note scrolls under a fixed toolbar, and More changes labels, color, history, and trash', async ({
  page,
}) => {
  test.setTimeout(90_000)
  await page.setViewportSize({ width: 1280, height: 800 })
  await page.goto('/')
  const body = Array.from({ length: 80 }, (_, index) => `Line ${index + 1} of the long practise note`).join('\n')
  await createNote(page, 'Practise', body)

  await page.getByRole('button', { name: /^Practise, Line 1/ }).click()
  const dialog = page.getByRole('dialog', { name: 'Note' })
  await expect(dialog).toBeVisible()

  const box = await dialog.boundingBox()
  expect(box).not.toBeNull()
  expect(Math.abs((box?.width ?? 0) - 600)).toBeLessThanOrEqual(1)
  expect(Math.abs((box?.x ?? 0) - 340)).toBeLessThanOrEqual(2)
  expect(Math.abs((box?.y ?? 0) - 48)).toBeLessThanOrEqual(2)
  expect(Math.abs((box?.height ?? 0) - (800 - 96))).toBeLessThanOrEqual(4)

  const scroller = dialog.locator('.note-modal-body')
  const toolbar = dialog.locator('.note-modal-actions')
  const before = await toolbar.boundingBox()
  const scrolled = await scroller.evaluate((node) => {
    node.scrollTop = node.scrollHeight
    return { top: node.scrollTop, overflow: node.scrollHeight > node.clientHeight + 20 }
  })
  expect(scrolled.overflow).toBe(true)
  expect(scrolled.top).toBeGreaterThan(20)
  const after = await toolbar.boundingBox()
  expect(Math.abs((after?.y ?? 0) - (before?.y ?? 0))).toBeLessThanOrEqual(1)
  await expect(toolbar.getByRole('button', { name: 'Close', exact: true })).toBeVisible()

  await toolbar.getByRole('button', { name: 'More', exact: true }).click()
  await dialog.getByRole('menuitem', { name: 'Change labels', exact: true }).click()
  await dialog.getByLabel('Enter label name').fill('Practice')
  await dialog.getByRole('button', { name: 'Create "Practice"', exact: true }).click()
  await expect(dialog.getByRole('checkbox', { name: 'Practice', exact: true })).toBeChecked()
  await expect(dialog.locator('.note-open-chip', { hasText: 'Practice' })).toBeVisible()

  await page.keyboard.press('Escape')
  await expect(dialog.getByRole('group', { name: 'Label note' })).toHaveCount(0)
  await expect(dialog).toBeVisible()

  await toolbar.getByRole('button', { name: 'More', exact: true }).click()
  await dialog.getByRole('menuitem', { name: 'Colors', exact: true }).click()
  await dialog.getByRole('button', { name: 'Yellow color', exact: true }).click()
  await expect(dialog).toHaveCSS('background-color', 'rgb(255, 244, 117)')

  await page.keyboard.press('Escape')
  await expect(dialog).toBeVisible()
  await toolbar.getByRole('button', { name: 'More', exact: true }).click()
  await dialog.getByRole('menuitem', { name: 'Version history', exact: true }).click()
  await expect(page).toHaveURL(/\/history\/[0-9a-f-]{36}$/)
  await expect(page.getByRole('list', { name: 'History' })).toBeVisible()

  await page.getByRole('button', { name: 'Back to note', exact: true }).click()
  await expect(dialog).toBeVisible()
  await toolbar.getByRole('button', { name: 'More', exact: true }).click()
  await dialog.getByRole('menuitem', { name: 'Delete note', exact: true }).click()
  await expect(dialog).toHaveCount(0)
  await expect(page.getByRole('status')).toContainText('Note moved to trash')
  await page.getByRole('button', { name: 'Undo', exact: true }).click()
  await expect(page.getByRole('button', { name: /^Practise,/ })).toBeVisible()
})

test('a long note scrolls its text while the chips, the editor actions, and Close stay put', async ({
  page,
}) => {
  test.setTimeout(90_000)
  await page.setViewportSize({ width: 1280, height: 800 })
  await page.goto('/')
  const body = Array.from({ length: 80 }, (_, index) => `Line ${index + 1} of the long practise note`).join('\n')
  await createNote(page, 'Practise', body)

  await page.getByRole('button', { name: /^Practise, Line 1/ }).click()
  const dialog = page.getByRole('dialog', { name: 'Note' })
  await expect(dialog).toBeVisible()

  await dialog.getByRole('button', { name: 'More', exact: true }).click()
  await dialog.getByRole('menuitem', { name: 'Change labels', exact: true }).click()
  await dialog.getByLabel('Enter label name').fill('Practice')
  await dialog.getByRole('button', { name: 'Create "Practice"', exact: true }).click()
  const chips = dialog.locator(':scope > .note-content-end')
  await expect(chips.locator('.note-open-chip', { hasText: 'Practice' })).toBeVisible()
  await page.keyboard.press('Escape')
  await expect(dialog.getByRole('group', { name: 'Label note' })).toHaveCount(0)

  const scroller = dialog.locator('.note-modal-body')
  const actions = dialog.locator(':scope > .editor-actions')
  const close = dialog.getByRole('button', { name: 'Close', exact: true })
  await expect(scroller.getByLabel('Title', { exact: true })).toBeVisible()
  await expect(scroller.locator('.note-content-end, .editor-actions')).toHaveCount(0)
  await expect(chips).toBeVisible()
  await expect(actions).toBeVisible()
  await expect(close).toBeVisible()

  const before = {
    chips: await chips.boundingBox(),
    actions: await actions.boundingBox(),
    close: await close.boundingBox(),
  }
  const scrolled = await scroller.evaluate((node) => {
    const title = node.querySelector('[aria-label="Title"]')
    const titleBefore = title?.getBoundingClientRect().top ?? 0
    node.scrollTop = node.scrollHeight
    const titleAfter = title?.getBoundingClientRect().top ?? 0
    return {
      top: node.scrollTop,
      overflow: node.scrollHeight > node.clientHeight + 20,
      titleDelta: titleBefore - titleAfter,
    }
  })
  expect(scrolled.overflow).toBe(true)
  expect(scrolled.top).toBeGreaterThan(20)
  expect(scrolled.titleDelta).toBeGreaterThan(20)

  const after = {
    chips: await chips.boundingBox(),
    actions: await actions.boundingBox(),
    close: await close.boundingBox(),
  }
  expect(Math.abs((after.chips?.y ?? 0) - (before.chips?.y ?? 0))).toBeLessThanOrEqual(1)
  expect(Math.abs((after.actions?.y ?? 0) - (before.actions?.y ?? 0))).toBeLessThanOrEqual(1)
  expect(Math.abs((after.close?.y ?? 0) - (before.close?.y ?? 0))).toBeLessThanOrEqual(1)
  await expect(chips).toBeVisible()
  await expect(actions).toBeVisible()
  await expect(close).toBeVisible()
})

async function createNote(page: Page, title: string, body: string) {
  await page.getByRole('button', { name: 'Take a note' }).click()
  await page.getByLabel('Title', { exact: true }).fill(title)
  await page.getByLabel('Body', { exact: true }).fill(body)
  await page.getByRole('heading', { name: 'Tracepad' }).click()
  await expect(page.getByRole('button', { name: `${title}, ${body}`, exact: true })).toBeVisible()
}

function cardBoxes(page: Page) {
  return page.evaluate(() =>
    Array.from(document.querySelectorAll('.board-cards > li'), (item) => {
      const box = item.getBoundingClientRect()
      return { x: box.x, y: box.y, width: box.width, height: box.height }
    }),
  )
}
