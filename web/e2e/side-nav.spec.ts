import { expect, test, type Locator } from '@playwright/test'

test('the top bar names the open menu, and Main menu hides the side names', async ({ page }) => {
  await page.goto('/')
  const nav = page.getByRole('navigation', { name: 'Views' })
  const notes = nav.getByRole('button', { name: 'Notes', exact: true })
  const heading = page.getByRole('heading', { level: 1 })

  await expect(heading).toHaveAccessibleName('Tracepad')
  await expect(heading.getByRole('link', { name: 'Tracepad', exact: true })).toBeVisible()
  await expect(notes).toHaveAttribute('aria-current', 'page')
  await expect(notes).toContainText('Notes')
  await expectYellow(notes)
  await expectClear(nav.getByRole('button', { name: 'Archive', exact: true }))

  await nav.getByRole('button', { name: 'Trash', exact: true }).click()
  await expect(heading).toHaveAccessibleName('Trash')
  await expect(heading.getByRole('link')).toHaveCount(0)
  const trash = nav.getByRole('button', { name: 'Trash', exact: true })
  await expect(trash).toHaveAttribute('aria-current', 'page')
  await expectYellow(trash)
  await expect(notes).not.toHaveAttribute('aria-current', 'page')

  await nav.getByRole('button', { name: 'Archive', exact: true }).click()
  await expect(heading).toHaveAccessibleName('Archive')
  await nav.getByRole('button', { name: 'Reminders', exact: true }).click()
  await expect(heading).toHaveAccessibleName('Reminders')

  await nav.getByRole('button', { name: 'Edit labels', exact: true }).click()
  const dialog = page.getByRole('dialog', { name: 'Edit labels' })
  const input = dialog.getByLabel('Create new label')
  await input.fill('6 mths daily coding TODO')
  await input.press('Enter')
  await dialog.getByRole('button', { name: 'Done', exact: true }).click()
  await expect(dialog).toHaveCount(0)

  const label = nav.getByRole('button', { name: '6 mths daily coding TODO', exact: true })
  await label.click()
  await expect(heading).toHaveAccessibleName('6 mths daily coding TODO')
  await expectYellow(label)

  const menu = page.getByRole('button', { name: 'Main menu', exact: true })
  await expect(menu).toHaveAttribute('title', 'Main menu')
  await menu.click()
  await expect(nav).toHaveClass(/is-collapsed/)
  await expect(label).not.toContainText('6 mths')
  await expect(notes).not.toContainText('Notes')
  await expect(page.getByRole('button', { name: 'List view', exact: true })).not.toContainText('List')
  await expect(heading).toHaveAccessibleName('6 mths daily coding TODO')
  await expectYellow(label)
  const box = await label.boundingBox()
  expect(box).not.toBeNull()
  expect(Math.abs((box?.width ?? 0) - (box?.height ?? 0))).toBeLessThan(2)

  await menu.click()
  await expect(nav).not.toHaveClass(/is-collapsed/)
  await expect(label).toContainText('6 mths daily coding TODO')
  await expect(notes).toContainText('Notes')
  await expectYellow(label)
})

test('the rail keeps the icons in place, and hovering it peeks over the board', async ({ page }) => {
  await page.goto('/')
  const nav = page.getByRole('navigation', { name: 'Views' })
  const notes = nav.getByRole('button', { name: 'Notes', exact: true })
  const archive = nav.getByRole('button', { name: 'Archive', exact: true })
  const menu = page.getByRole('button', { name: 'Main menu', exact: true })
  const column = page.locator('.board-column')
  await expect(notes).toHaveAttribute('aria-current', 'page')

  const navBox = (await nav.boundingBox())!
  expect(navBox.x).toBe(0)
  expect(navBox.width).toBe(280)
  const notesBox = (await notes.boundingBox())!
  expect(notesBox.x).toBe(0)
  expect(notesBox.height).toBe(48)
  expect(await iconCenterX(notes)).toBe(36)
  expect((await column.boundingBox())!.x).toBe(280 + 16)

  await menu.click()
  await expect(nav).toHaveClass(/is-collapsed/)
  await expect(menu).toHaveAttribute('aria-expanded', 'false')
  await expect.poll(async () => (await nav.boundingBox())!.width).toBe(80)
  expect(await iconCenterX(notes)).toBe(36)
  const circle = (await notes.boundingBox())!
  expect(circle.x).toBe(12)
  expect(circle.width).toBe(48)
  expect(circle.height).toBe(48)
  await expect(notes).not.toContainText('Notes')
  const columnX = (await column.boundingBox())!.x
  expect(columnX).toBe(80 + 16)

  await page.mouse.move(36, (await archive.boundingBox())!.y + 24)
  await expect(nav).toHaveClass(/is-peeking/)
  await expect(archive).toContainText('Archive')
  const list = nav.locator('.side-links')
  await expect.poll(async () => (await list.boundingBox())!.width).toBe(280)
  expect((await nav.boundingBox())!.width).toBe(80)
  expect((await column.boundingBox())!.x).toBe(columnX)
  await expect(menu).toHaveAttribute('aria-expanded', 'false')

  await archive.click()
  await expect(page.getByRole('heading', { level: 1 })).toHaveAccessibleName('Archive')
  await expect(nav).not.toHaveClass(/is-peeking/)
  await expect(archive).toHaveAttribute('aria-current', 'page')
  await expect(archive).not.toContainText('Archive')
  await expect.poll(async () => (await list.boundingBox())!.width).toBe(80)
  await expectYellow(archive)

  await page.mouse.move(600, 400)
  await nav.getByRole('button', { name: 'Reminders', exact: true }).focus()
  await expect(nav).toHaveClass(/is-peeking/)
  await page.keyboard.press('Shift+Tab')
  await page.keyboard.press('Shift+Tab')
  await expect(nav).not.toHaveClass(/is-peeking/)
  await expect(menu).toHaveAttribute('aria-expanded', 'false')
})

async function iconCenterX(row: Locator): Promise<number> {
  const box = (await row.locator('svg').boundingBox())!
  return box.x + box.width / 2
}

async function expectYellow(locator: Locator) {
  await expect
    .poll(async () => locator.evaluate((el) => getComputedStyle(el).backgroundColor))
    .toBe('rgb(253, 235, 200)')
}

async function expectClear(locator: Locator) {
  await expect
    .poll(async () => locator.evaluate((el) => getComputedStyle(el).backgroundColor))
    .toBe('rgba(0, 0, 0, 0)')
}
