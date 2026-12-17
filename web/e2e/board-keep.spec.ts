import { expect, test, type Locator, type Page } from '@playwright/test'
import { currentSort } from './boardHeader'

// Task 37.8: Keep's board, measured in a real browser.
test.use({ viewport: { width: 1280, height: 900 } })

async function createNote(page: Page, title: string, body: string) {
  await page.getByRole('button', { name: 'Take a note' }).click()
  await page.getByLabel('Title').fill(title)
  await page.getByLabel('Body').fill(body)
  await page.getByRole('heading', { name: 'Tracepad' }).click()
  await expect(page.getByRole('button', { name: `${title}, ${body}`, exact: true })).toBeVisible()
  await expect(page.getByLabel('Title')).toHaveCount(0)
}

function cardLabels(page: Page): Promise<string[]> {
  return page
    .getByRole('list', { name: 'Board' })
    .locator('button.note-card:visible')
    .evaluateAll((cards) => cards.map((card) => card.getAttribute('aria-label') ?? ''))
}

async function box(locator: Locator) {
  const found = await locator.boundingBox()
  if (!found) throw new Error('no box')
  return found
}

async function drag(page: Page, from: Locator, to: Locator) {
  const fromBox = await box(from)
  const toBox = await box(to)
  await page.mouse.move(fromBox.x + fromBox.width / 2, fromBox.y + 20)
  await page.mouse.down()
  await page.mouse.move(toBox.x + toBox.width / 2, toBox.y + 20, { steps: 25 })
  await page.mouse.up()
}

test('the Take a note bar, the empty page, 240px grid cards, a 600px list, fading actions, and drag', async ({
  page,
}) => {
  test.setTimeout(90_000)
  await page.goto('/')

  const bar = page.getByRole('button', { name: 'Take a note' })
  const barBox = await box(bar)
  expect(barBox.height).toBeCloseTo(46, 0)
  expect(barBox.width).toBeCloseTo(600, 0)
  const column = await box(page.locator('.board-column'))
  expect(Math.abs(barBox.x - column.x - (column.x + column.width - (barBox.x + barBox.width)))).toBeLessThanOrEqual(1)
  await expect(bar).toHaveCSS('font-size', '16px')
  await expect(bar).toHaveCSS('font-weight', '500')
  await expect(bar).toHaveCSS('border-top-style', 'none')

  const empty = page.locator('.empty-state')
  await expect(empty).toHaveText('Take a note')
  await expect(empty).toHaveCSS('font-size', '22px')
  const icon = await box(page.locator('.board-empty-icon svg'))
  expect(icon.width).toBeCloseTo(120, 0)
  expect(icon.height).toBeCloseTo(120, 0)

  await bar.click()
  const create = page.getByRole('group', { name: 'Note' })
  const createBox = await box(create)
  expect(createBox.width).toBeCloseTo(600, 0)
  await expect(create).toHaveCSS('padding-top', '12px')
  await expect(create).toHaveCSS('padding-left', '16px')
  await page.getByRole('heading', { name: 'Tracepad' }).click()

  const longBody = Array.from({ length: 30 }, (_, index) => `Line ${index + 1}`).join('\n')
  await createNote(page, 'Long', longBody)
  await createNote(page, 'Three', 'c')
  await createNote(page, 'Two', 'b')
  await createNote(page, 'One', 'a')
  await page.mouse.move(0, 0)

  const cards = page.getByRole('list', { name: 'Board' }).locator('button.note-card')
  await expect(cards).toHaveCount(4)
  const boxes = await cards.evaluateAll((elements) =>
    elements.map((element) => {
      const rect = element.getBoundingClientRect()
      return { x: rect.x, y: rect.y, width: rect.width }
    }),
  )
  for (const each of boxes) expect(each.width).toBeCloseTo(240, 0)
  const row = boxes.filter((each) => Math.abs(each.y - boxes[0].y) < 2).sort((a, b) => a.x - b.x)
  // 1280 - 280 side list - 16 gap - 32 padding leaves room for three 256px columns.
  expect(row.length).toBe(3)
  for (let index = 1; index < row.length; index += 1) {
    expect(row[index].x - (row[index - 1].x + row[index - 1].width)).toBeCloseTo(16, 0)
  }
  const left = row[0].x - column.x
  const right = column.x + column.width - (row[row.length - 1].x + row[row.length - 1].width)
  expect(Math.abs(left - right)).toBeLessThanOrEqual(1)

  const longCard = page.getByRole('button', { name: /^Long,/ })
  const preview = longCard.locator('.note-preview')
  await expect(preview).toHaveCSS('-webkit-line-clamp', '18')
  expect((await box(preview)).height).toBeCloseTo(18 * 20, 0)

  const one = page.getByRole('button', { name: 'One, a', exact: true })
  const actions = one.locator('.note-card-actions')
  await expect(actions).toHaveCSS('opacity', '0')
  await expect(actions).toHaveCSS('transition-duration', '0.2s, 0.2s')
  await one.hover()
  await expect(actions).toHaveCSS('opacity', '1')
  await expect(actions).toHaveCSS('visibility', 'visible')
  const pin = actions.getByRole('button', { name: 'Pin', exact: true })
  const pinBox = await box(pin)
  expect(pinBox.width).toBeCloseTo(34, 0)
  expect((await box(pin.locator('svg'))).width).toBeCloseTo(18, 0)
  await expect(one).toHaveCSS('box-shadow', /rgba/)
  await page.mouse.move(0, 0)
  await expect(actions).toHaveCSS('opacity', '0')
  await expect(one).toHaveCSS('box-shadow', 'none')

  // Dragging still reorders and switches the sort to Custom (task 17.1).
  await drag(page, page.getByRole('button', { name: 'Three, c', exact: true }), one)
  await expect.poll(() => currentSort(page)).toBe('custom')
  await expect.poll(async () => (await cardLabels(page))[0]).toBe('Three, c')

  await page.getByRole('button', { name: 'List view', exact: true }).click()
  await expect(page.getByRole('list', { name: 'Board' })).toHaveAttribute('data-layout', 'list')
  await page.mouse.move(0, 0)
  const listBoxes = await cards.evaluateAll((elements) =>
    elements.map((element) => {
      const rect = element.getBoundingClientRect()
      return { x: rect.x, y: rect.y, width: rect.width, height: rect.height }
    }),
  )
  for (const each of listBoxes) {
    expect(each.width).toBeLessThanOrEqual(600.5)
    expect(each.width).toBeGreaterThan(599)
    const listLeft = each.x - column.x
    const listRight = column.x + column.width - (each.x + each.width)
    expect(Math.abs(listLeft - listRight)).toBeLessThanOrEqual(1)
  }
  const sorted = [...listBoxes].sort((a, b) => a.y - b.y)
  for (let index = 1; index < sorted.length; index += 1) {
    expect(sorted[index].y - (sorted[index - 1].y + sorted[index - 1].height)).toBeCloseTo(16, 0)
  }
  await expect(preview).toHaveCSS('-webkit-line-clamp', '6')
  expect((await box(preview)).height).toBeCloseTo(6 * 20, 0)
})

for (const scheme of ['light', 'dark'] as const) {
  test(`a colored card's hover icons use the ${scheme} fill, and the bar has its ${scheme} border`, async ({
    page,
  }) => {
    await page.emulateMedia({ colorScheme: scheme })
    await page.goto('/')
    await expect(page.getByRole('button', { name: 'Take a note' })).toHaveCSS(
      'border-top-style',
      scheme === 'dark' ? 'solid' : 'none',
    )
    await createNote(page, 'Tinted', 'red')
    const card = page.getByRole('button', { name: 'Tinted, red', exact: true })
    await card.click()
    const dialog = page.getByRole('dialog', { name: 'Note' })
    await dialog.getByRole('button', { name: 'More', exact: true }).click()
    await dialog.getByRole('menuitem', { name: 'Colors', exact: true }).click()
    await dialog.getByRole('button', { name: 'Red color', exact: true }).click()
    await page.keyboard.press('Escape')
    await dialog.getByRole('button', { name: 'Close', exact: true }).click()
    await expect(dialog).toHaveCount(0)
    await expect(card).toHaveAttribute('data-color', /.+/)
    await card.hover()
    const pin = card.locator('.note-card-actions').getByRole('button', { name: 'Pin', exact: true })
    await pin.hover()
    await expect(pin).toHaveCSS(
      'background-color',
      scheme === 'dark' ? 'rgba(255, 255, 255, 0.12)' : 'rgba(0, 0, 0, 0.08)',
    )
  })
}
