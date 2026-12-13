import { expect, test, type Page } from '@playwright/test'

// Task 37.9: Keep's open-note modal, in both themes.
for (const scheme of ['light', 'dark'] as const) {
  test.describe(`open note in ${scheme}`, () => {
    test.use({ colorScheme: scheme })

    test('is 600px wide and 48px from the top; the text scrolls while the chips, date and toolbar stay put', async ({
      page,
    }) => {
      test.setTimeout(90_000)
      await page.setViewportSize({ width: 1280, height: 800 })
      await page.goto('/')
      const body = Array.from({ length: 80 }, (_, index) => `Line ${index + 1} of the long note`).join('\n')
      await createNote(page, 'Long', body)
      await page.getByRole('button', { name: /^Long, Line 1/ }).click()
      const dialog = page.getByRole('dialog', { name: 'Note' })
      await expect(dialog).toBeVisible()
      await dialog.getByRole('button', { name: 'More', exact: true }).click()
      await dialog.getByRole('menuitem', { name: 'Change labels', exact: true }).click()
      await dialog.getByLabel('Enter label name').fill('Work')
      await dialog.getByRole('button', { name: 'Create "Work"', exact: true }).click()
      await page.keyboard.press('Escape')
      await expect(dialog.getByRole('group', { name: 'Label note' })).toHaveCount(0)

      const box = await dialog.boundingBox()
      expect(Math.abs((box?.width ?? 0) - 600)).toBeLessThanOrEqual(1)
      expect(Math.abs((box?.x ?? 0) - 340)).toBeLessThanOrEqual(2)
      expect(Math.abs((box?.y ?? 0) - 48)).toBeLessThanOrEqual(1)
      expect(box?.height ?? 0).toBeLessThanOrEqual(800 - 96 + 1)
      await expect(page.getByTestId('note-modal-backdrop')).toHaveCSS(
        'background-color',
        scheme === 'light' ? 'rgba(20, 33, 61, 0.5)' : 'rgba(0, 0, 0, 0.6)',
      )
      await expect(dialog).toHaveCSS('border-top-width', scheme === 'dark' ? '1px' : '0px')

      const title = dialog.getByLabel('Title', { exact: true })
      await expect(title).toHaveCSS('font-size', '22px')
      await expect(title).toHaveCSS('font-weight', '400')
      await expect(title).toHaveCSS('line-height', '28px')
      const text = dialog.getByLabel('Body', { exact: true })
      await expect(text).toHaveCSS('font-size', '16px')
      await expect(text).toHaveCSS('line-height', '24px')

      const pin = dialog.getByRole('button', { name: 'Pin', exact: true })
      const pinBox = await pin.boundingBox()
      expect(pinBox?.width).toBe(40)
      // 8px from the modal's right edge (the dark hairline is 1px of that).
      expect(Math.abs((box?.x ?? 0) + (box?.width ?? 0) - ((pinBox?.x ?? 0) + (pinBox?.width ?? 0)) - 8)).toBeLessThanOrEqual(
        1,
      )

      const toolbar = dialog.locator(':scope > .note-modal-actions')
      expect((await toolbar.boundingBox())?.height).toBe(48)
      const more = toolbar.getByRole('button', { name: 'More', exact: true })
      expect((await more.boundingBox())?.width).toBe(34)
      expect((await more.locator('svg').boundingBox())?.width).toBe(18)
      const close = toolbar.getByRole('button', { name: 'Close', exact: true })
      await expect(close).toHaveText('Close')
      await expect(close).toHaveCSS('font-size', '14px')
      await expect(close).toHaveCSS('font-weight', '500')
      expect((await close.boundingBox())?.height).toBe(36)

      const chip = dialog.locator(':scope > .note-content-end .note-open-chip', { hasText: 'Work' })
      const edited = dialog.locator(':scope > .note-content-end .note-edited')
      await expect(chip).toHaveCSS('height', '24px')
      await expect(edited).toHaveCSS('font-size', '12px')
      const chipBox = await chip.boundingBox()
      const editedBox = await edited.boundingBox()
      expect(Math.abs((chipBox?.x ?? 0) - (box?.x ?? 0) - 16)).toBeLessThanOrEqual(1)
      expect(Math.abs((box?.x ?? 0) + (box?.width ?? 0) - ((editedBox?.x ?? 0) + (editedBox?.width ?? 0)) - 16)).toBeLessThanOrEqual(1)
      // On the chips' line.
      expect(Math.abs((editedBox?.y ?? 0) - (chipBox?.y ?? 0))).toBeLessThanOrEqual(1)

      const scroller = dialog.locator('.note-modal-body')
      const before = { chip: chipBox, edited: editedBox, close: await close.boundingBox() }
      const scrolled = await scroller.evaluate((node) => {
        node.scrollTop = node.scrollHeight
        return { top: node.scrollTop, overflow: node.scrollHeight > node.clientHeight + 20 }
      })
      expect(scrolled.overflow).toBe(true)
      expect(scrolled.top).toBeGreaterThan(20)
      expect((await chip.boundingBox())?.y).toBe(before.chip?.y)
      expect((await edited.boundingBox())?.y).toBe(before.edited?.y)
      expect((await close.boundingBox())?.y).toBe(before.close?.y)
      expect((await title.boundingBox())?.y ?? 0).toBeLessThan((box?.y ?? 0) - 20)

      await close.click()
      await expect(dialog).toHaveCount(0)
      await page.getByRole('button', { name: /^Long, Line 1/ }).click()
      await expect(dialog).toBeVisible()
      await page.keyboard.press('Escape')
      await expect(dialog).toHaveCount(0)
    })

    test('checklist rows are 32px with 18px boxes, and their buttons show on hover', async ({ page }) => {
      await page.setViewportSize({ width: 1280, height: 800 })
      await page.goto('/')
      await createNote(page, 'List', 'Milk\nBread')
      await page.getByRole('button', { name: /^List,/ }).click()
      const dialog = page.getByRole('dialog', { name: 'Note' })
      await dialog.getByRole('button', { name: 'More', exact: true }).click()
      await dialog.getByRole('menuitem', { name: 'Show checkboxes', exact: true }).click()
      const box = dialog.getByRole('checkbox', { name: 'Tick Milk' })
      await expect(box).toBeVisible()
      expect((await box.boundingBox())?.width).toBe(18)
      const row = dialog.locator('.checklist-item').first()
      expect((await row.boundingBox())?.height ?? 0).toBeGreaterThanOrEqual(32)
      const remove = dialog.getByRole('button', { name: 'Remove Milk', exact: true })
      expect((await remove.boundingBox())?.width).toBe(28)
      await dialog.getByLabel('Title', { exact: true }).focus()
      await page.mouse.move(5, 5)
      await expect(remove).toHaveCSS('opacity', '0')
      await row.hover()
      await expect(remove).toHaveCSS('opacity', '1')
      await dialog.getByRole('button', { name: 'Move Milk down', exact: true }).click()
      await expect(dialog.locator('.checklist-text').first()).toHaveValue('Bread')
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
