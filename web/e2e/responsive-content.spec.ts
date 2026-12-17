import { expect, test, type Locator, type Page } from '@playwright/test'

/** Task 37.12: the board, the open note, the pop-ups and touch at every width. */
const SIZES = [
  { width: 360, height: 740 },
  { width: 768, height: 1024 },
  { width: 1280, height: 800 },
  { width: 1920, height: 1080 },
] as const

const NOTE_ID = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa'

type Seed = { id: string; title: string; body: string }

/**
 * Writes notes straight into IndexedDB, then reloads, so the board starts with them. With
 * `history`, the first note gets an older version and an open conflict as well.
 */
async function seed(page: Page, notes: Seed[], { history = false } = {}) {
  await page.goto('/home')
  await expect(page.getByRole('button', { name: 'Take a note' })).toBeEnabled()
  await page.evaluate(
    async ({ notes, history }) => {
      const db = await new Promise<IDBDatabase>((resolve, reject) => {
        const request = indexedDB.open('tracepad')
        request.onsuccess = () => resolve(request.result)
        request.onerror = () => reject(request.error)
      })
      const stores = ['notes', 'noteVersions', ...(history ? ['conflicts'] : [])]
      const tx = db.transaction(stores, 'readwrite')
      const base = Date.parse('2026-11-24T10:00:00.000Z')
      notes.forEach((note, index) => {
        const at = new Date(base + index * 60_000).toISOString()
        const version = (id: string, body: string, parent: string | null, when: string) => ({
          id,
          noteId: note.id,
          parentVersionId: parent,
          deviceId: 'device-seed',
          kind: 'text',
          title: note.title,
          body,
          checklistItems: null,
          createdAt: when,
          receivedAt: null,
        })
        const withHistory = history && index === 0
        const older = new Date(base - 3_600_000).toISOString()
        if (withHistory) {
          tx.objectStore('noteVersions').put(version(`${note.id}-v0`, 'alpha', null, older))
          tx.objectStore('noteVersions').put(version(`${note.id}-v2`, 'gamma', `${note.id}-v0`, at))
          tx.objectStore('conflicts').put({
            id: `${note.id}-c`,
            noteId: note.id,
            mergedVersionId: `${note.id}-v1`,
            conflictingVersionId: `${note.id}-v2`,
            detectedAt: at,
            resolvedAt: null,
            chosenVersionId: null,
          })
        }
        tx.objectStore('noteVersions').put(version(`${note.id}-v1`, note.body, withHistory ? `${note.id}-v0` : null, at))
        tx.objectStore('notes').put({
          id: note.id,
          userId: null,
          currentVersionId: `${note.id}-v1`,
          isPinned: false,
          isArchived: false,
          color: null,
          trashedAt: null,
          createdAt: at,
          updatedAt: at,
          sortPosition: null,
          serverUpdatedAt: null,
        })
      })
      await new Promise<void>((resolve, reject) => {
        tx.oncomplete = () => resolve()
        tx.onerror = () => reject(tx.error)
      })
      db.close()
    },
    { notes, history },
  )
  await page.reload()
  await expect(page.locator('.note-card')).toHaveCount(notes.length)
}

function notes(count: number, body = (index: number) => `Body ${index}`): Seed[] {
  return Array.from({ length: count }, (_, index) => ({
    id: index === 0 ? NOTE_ID : `bbbbbbbb-bbbb-4bbb-8bbb-${String(index).padStart(12, '0')}`,
    title: `Note ${index}`,
    body: body(index),
  }))
}

/** The page never scrolls sideways: its scroll width is the viewport's width. */
async function expectNoSideScroll(page: Page, where: string) {
  const sizes = await page.evaluate(() => ({
    scroll: document.documentElement.scrollWidth,
    viewport: window.innerWidth,
  }))
  expect(sizes.scroll, where).toBe(sizes.viewport)
}

/** The element sits inside the screen, 8px in from each edge. */
async function expectOnScreen(page: Page, locator: Locator, what: string) {
  const box = await locator.boundingBox()
  const screen = await page.evaluate(() => ({
    width: document.documentElement.clientWidth,
    height: window.visualViewport?.height ?? window.innerHeight,
  }))
  expect(box, what).not.toBeNull()
  expect(box!.x, `${what} left`).toBeGreaterThanOrEqual(8 - 0.5)
  expect(box!.y, `${what} top`).toBeGreaterThanOrEqual(8 - 0.5)
  expect(box!.x + box!.width, `${what} right`).toBeLessThanOrEqual(screen.width - 8 + 0.5)
  expect(box!.y + box!.height, `${what} bottom`).toBeLessThanOrEqual(screen.height - 8 + 0.5)
}

/** Saves a screenshot in the test's output folder and attaches it to the report. */
async function shot(page: Page, name: string) {
  const path = test.info().outputPath(`${name}.png`)
  await page.screenshot({ path })
  await test.info().attach(name, { path, contentType: 'image/png' })
}

async function setTheme(page: Page, colorScheme: 'light' | 'dark') {
  await page.emulateMedia({ colorScheme })
  await page.evaluate((scheme) => localStorage.setItem('tracepad.theme', scheme), colorScheme)
  await page.reload()
  await expect(page.locator('html')).toHaveAttribute('data-theme', colorScheme)
}

/** The cards' boxes in the grid, left to right then top to bottom. */
async function cardBoxes(page: Page) {
  return page.locator('.board-pack .note-card').evaluateAll((cards) =>
    cards.map((card) => {
      const box = card.getBoundingClientRect()
      return { label: card.getAttribute('aria-label') ?? '', left: box.left, right: box.right, top: box.top, width: box.width }
    }),
  )
}

/** The cards' labels in reading order. */
async function readingOrder(page: Page): Promise<string[]> {
  const boxes = await cardBoxes(page)
  return boxes
    .sort((a, b) => Math.round(a.top) - Math.round(b.top) || a.left - b.left)
    .map((box) => box.label)
}

test.describe('a phone: 360×740, touch', () => {
  test.use({ viewport: { width: 360, height: 740 }, hasTouch: true, isMobile: true })

  test('two even grid columns, a full-width list, and no hover actions', async ({ page }) => {
    await seed(page, notes(6))
    expect(await page.evaluate(() => window.matchMedia('(hover: none), (pointer: coarse)').matches)).toBe(true)

    const boxes = await cardBoxes(page)
    const lefts = [...new Set(boxes.map((box) => Math.round(box.left)))].sort((a, b) => a - b)
    expect(lefts).toHaveLength(2)
    for (const box of boxes) expect(box.width).toBeCloseTo(boxes[0].width, 0)
    const left = boxes.find((box) => Math.round(box.left) === lefts[0])!
    const right = boxes.find((box) => Math.round(box.left) === lefts[1])!
    expect(left.left).toBeCloseTo(8, 0)
    expect(right.right).toBeCloseTo(352, 0)
    expect(right.left - left.right).toBeCloseTo(8, 0)
    // Card text keeps its size; the 120px minimum height is gone.
    const card = page.locator('.note-card').first()
    await expect(card.locator('.note-title')).toHaveCSS('font-size', '16px')
    await expect(card.locator('.note-preview')).toHaveCSS('font-size', '14px')
    await expect(card).toHaveCSS('min-height', '0px')
    // No hover actions on a touch screen.
    await expect(page.locator('.note-card-actions')).toHaveCount(0)

    const takeNote = await page.getByRole('button', { name: 'Take a note' }).boundingBox()
    expect(takeNote!.x).toBeCloseTo(16, 0)
    expect(takeNote!.width).toBeCloseTo(328, 0)
    await expect(page.getByRole('button', { name: 'Take a note' })).toHaveCSS('margin-top', '16px')

    await page.getByRole('button', { name: 'More options' }).click()
    await page.getByRole('menuitemradio', { name: 'List', exact: true }).click()
    await expect(page.getByRole('list', { name: 'Board' })).toHaveAttribute('data-layout', 'list')
    for (const box of await page.locator('.note-card').evaluateAll((cards) =>
      cards.map((card) => card.getBoundingClientRect().toJSON() as DOMRect),
    )) {
      expect(box.left).toBeCloseTo(8, 0)
      expect(box.right).toBeCloseTo(352, 0)
    }
    await expectNoSideScroll(page, 'list')
  })

  test('the empty pages are smaller', async ({ page }) => {
    await page.goto('/trash')
    const empty = page.locator('.board-empty')
    await expect(empty).toBeVisible()
    await expect(empty).toHaveCSS('margin-top', `${0.15 * 740}px`)
    await expect(empty.locator('.icon')).toHaveCSS('width', '96px')
    await expect(empty.locator('.empty-state')).toHaveCSS('font-size', '18px')
  })

  test('a tap opens a full-screen note whose toolbar stays above the keyboard', async ({ page }) => {
    await seed(page, notes(2))
    await page.getByRole('button', { name: 'Note 0, Body 0' }).tap()
    const dialog = page.getByRole('dialog', { name: 'Note' })
    await expect(dialog).toBeVisible()
    await expect(dialog).toHaveClass(/note-modal-full/)
    const box = await dialog.boundingBox()
    expect(box).toEqual({ x: 0, y: 0, width: 360, height: 740 })
    await expect(dialog).toHaveCSS('border-radius', '0px')

    const toolbar = dialog.locator('.note-modal-actions')
    const body = dialog.getByLabel('Body')
    await body.tap()
    await expect(body).toBeFocused()
    const bottom = async () => {
      const bar = await toolbar.boundingBox()
      return bar!.y + bar!.height
    }
    const visible = () => page.evaluate(() => window.visualViewport!.height)
    expect(await bottom()).toBeLessThanOrEqual(await visible())
    expect(await bottom()).toBeGreaterThan((await visible()) - 1)

    // A keyboard opening shrinks the visual viewport; the toolbar moves up to sit right above it.
    await page.evaluate(() => {
      Object.defineProperty(window.visualViewport, 'height', { configurable: true, get: () => 400 })
      window.visualViewport!.dispatchEvent(new Event('resize'))
    })
    await expect.poll(bottom).toBeLessThanOrEqual(400)
    expect(await bottom()).toBeGreaterThan(399)
    await expect(toolbar).toBeInViewport()

    // Typing never waits on any of it.
    await page.keyboard.type(' and more')
    await expect(body).toHaveValue('Body 0 and more')
    await expectNoSideScroll(page, 'open note')
  })

  test('More and the label picker stay on screen; trashing shows a full-width snackbar', async ({ page }) => {
    await seed(page, notes(2))
    await page.getByRole('button', { name: 'Note 0, Body 0' }).tap()
    const dialog = page.getByRole('dialog', { name: 'Note' })
    await dialog.getByRole('button', { name: 'More', exact: true }).tap()
    await expectOnScreen(page, dialog.getByRole('menu', { name: 'More' }), 'More')
    await dialog.getByRole('menuitem', { name: 'Change labels' }).tap()
    await expectOnScreen(page, dialog.getByRole('group', { name: 'Label note' }), 'Label picker')
    await page.keyboard.press('Escape')

    await dialog.getByRole('button', { name: 'More', exact: true }).tap()
    await dialog.getByRole('menuitem', { name: 'Colors' }).tap()
    await expectOnScreen(page, dialog.getByRole('group', { name: 'Colors' }), 'Color picker')
    await page.keyboard.press('Escape')

    await dialog.getByRole('button', { name: 'More', exact: true }).tap()
    await dialog.getByRole('menuitem', { name: 'Remind me' }).tap()
    await expectOnScreen(page, dialog.locator('.note-reminder-panel'), 'Reminder panel')
    await page.keyboard.press('Escape')

    await dialog.getByRole('button', { name: 'More', exact: true }).tap()
    await dialog.getByRole('menuitem', { name: 'Delete note' }).tap()
    const snackbar = page.locator('.snackbar')
    await expect(snackbar).toBeVisible()
    const bar = await snackbar.boundingBox()
    expect(bar!.x).toBeCloseTo(8, 0)
    expect(bar!.width).toBeCloseTo(344, 0)
    expect(bar!.y + bar!.height).toBeCloseTo(740 - 8, 0)
  })

  test('the header menus and the account card stay on screen', async ({ page }) => {
    await page.goto('/home')
    await page.getByRole('button', { name: 'More options' }).tap()
    await expectOnScreen(page, page.getByRole('menu', { name: 'More options' }), 'More options')
    await page.keyboard.press('Escape')
    await page.getByRole('button', { name: 'Account', exact: true }).tap()
    const card = page.getByRole('dialog', { name: 'Account' })
    await expectOnScreen(page, card, 'Account card')
    expect((await card.boundingBox())!.width).toBeCloseTo(344, 0)
  })

  test('a finger swipe over the cards scrolls the page and drags nothing', async ({ page }) => {
    await seed(page, notes(12, (index) => `Line ${index}. `.repeat(20)))
    const before = await readingOrder(page)
    await page.evaluate(() => {
      ;(window as unknown as { dragged: boolean }).dragged = false
      new MutationObserver(() => {
        if (document.querySelector('.muuri-item-dragging')) (window as unknown as { dragged: boolean }).dragged = true
      }).observe(document.body, { subtree: true, attributes: true, attributeFilter: ['class'] })
    })
    const card = await page.locator('.note-card').nth(2).boundingBox()
    const x = card!.x + card!.width / 2
    const y = card!.y + card!.height / 2
    const cdp = await page.context().newCDPSession(page)
    await cdp.send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [{ x, y }] })
    for (let step = 1; step <= 10; step += 1) {
      await cdp.send('Input.dispatchTouchEvent', { type: 'touchMove', touchPoints: [{ x, y: y - step * 30 }] })
    }
    await cdp.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] })

    await expect.poll(() => page.evaluate(() => window.scrollY)).toBeGreaterThan(0)
    expect(await page.evaluate(() => (window as unknown as { dragged: boolean }).dragged)).toBe(false)
    await expect(page.getByRole('dialog', { name: 'Note' })).toHaveCount(0)
    await page.evaluate(() => window.scrollTo(0, 0))
    expect(await readingOrder(page)).toEqual(before)
    expect(await page.evaluate(() => localStorage.getItem('tracepad.boardSort'))).not.toBe('custom')
  })

  test('a 300ms press, then a move, drags a card to a new place', async ({ page }) => {
    await seed(page, notes(4))
    const before = await readingOrder(page)
    const boxes = await cardBoxes(page)
    const from = boxes.find((box) => box.label === before[0])!
    const to = boxes.find((box) => box.label === before[3])!
    const fromCard = await page.getByRole('button', { name: before[0] }).boundingBox()
    const toCard = await page.getByRole('button', { name: before[3] }).boundingBox()
    const start = { x: from.left + from.width / 2, y: fromCard!.y + fromCard!.height / 2 }
    const end = { x: to.left + to.width / 2, y: toCard!.y + toCard!.height / 2 }
    const cdp = await page.context().newCDPSession(page)
    await cdp.send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [start] })
    await page.waitForTimeout(450)
    for (let step = 1; step <= 20; step += 1) {
      const x = start.x + ((end.x - start.x) * step) / 20
      const y = start.y + ((end.y - start.y) * step) / 20
      await cdp.send('Input.dispatchTouchEvent', { type: 'touchMove', touchPoints: [{ x, y }] })
      await page.waitForTimeout(16)
    }
    await page.waitForTimeout(100)
    await cdp.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] })
    await expect.poll(() => page.evaluate(() => localStorage.getItem('tracepad.boardSort'))).toBe('custom')
    await expect.poll(() => readingOrder(page)).not.toEqual(before)
    await expect(page.getByRole('dialog', { name: 'Note' })).toHaveCount(0)
  })

  test('history compare stacks with the older version first, and the timeline wraps', async ({ page }) => {
    await seed(page, notes(1), { history: true })
    await page.goto(`/history/${NOTE_ID}`)
    await expect(page.getByRole('list', { name: 'History' }).locator('.note-card')).toHaveCount(3)
    await expectNoSideScroll(page, 'history')
    await page.getByRole('checkbox', { name: 'Select Note 0: alpha' }).check()
    await page.getByRole('checkbox', { name: 'Select Note 0: Body 0' }).check()
    await page.getByRole('button', { name: 'Compare' }).click()
    const older = await page.getByRole('region', { name: 'Older version' }).boundingBox()
    const newer = await page.getByRole('region', { name: 'Newer version' }).boundingBox()
    expect(older!.y + older!.height).toBeLessThanOrEqual(newer!.y)
    expect(older!.x).toBeCloseTo(newer!.x, 0)
    expect(older!.width).toBeCloseTo(newer!.width, 0)
    expect(older!.width).toBeGreaterThan(300)
    await expectNoSideScroll(page, 'history compare')

    await page.goto(`/conflict/${NOTE_ID}`)
    const outgoing = await page.getByRole('region', { name: 'Outgoing version' }).boundingBox()
    const incoming = await page.getByRole('region', { name: 'Incoming version' }).boundingBox()
    expect(outgoing!.y + outgoing!.height).toBeLessThanOrEqual(incoming!.y)
    expect(outgoing!.width).toBeCloseTo(incoming!.width, 0)
    await expectNoSideScroll(page, 'conflict')
  })
})

test.describe('the grid keeps two columns where two 240px cards do not fit', () => {
  for (const { width, openList } of [
    { width: 631, openList: false },
    { width: 700, openList: true },
  ]) {
    test(`${width}px wide${openList ? ', side list open' : ''}`, async ({ page }) => {
      await page.setViewportSize({ width, height: 964 })
      await seed(page, notes(5))
      if (openList) {
        await page.getByRole('button', { name: 'Main menu', exact: true }).click()
        await expect(page.locator('.side-list')).not.toHaveClass(/is-collapsed/)
      }
      await expect
        .poll(async () => new Set((await cardBoxes(page)).map((box) => Math.round(box.left))).size)
        .toBe(2)
      const boxes = await cardBoxes(page)
      const lefts = [...new Set(boxes.map((box) => Math.round(box.left)))].sort((a, b) => a - b)
      const left = boxes.find((box) => Math.round(box.left) === lefts[0])!
      const right = boxes.find((box) => Math.round(box.left) === lefts[1])!
      for (const box of boxes) expect(box.width).toBeCloseTo(left.width, 0)
      expect(left.width).toBeLessThan(240)
      // 16px apart, and together they fill the pack less its items' 8px outer padding.
      expect(right.left - left.right).toBeCloseTo(16, 0)
      const pack = await page.locator('.board-pack').first().boundingBox()
      expect(left.left - pack!.x).toBeCloseTo(8, 0)
      expect(pack!.x + pack!.width - right.right).toBeLessThanOrEqual(9)
      await expectNoSideScroll(page, `${width}px grid`)
    })
  }
})

test.describe('compare panes at 840px and up', () => {
  for (const width of [839, 840]) {
    test(`${width}px wide`, async ({ page }) => {
      await page.setViewportSize({ width, height: 900 })
      await seed(page, notes(1), { history: true })
      await page.goto(`/conflict/${NOTE_ID}`)
      const outgoing = await page.getByRole('region', { name: 'Outgoing version' }).boundingBox()
      const incoming = await page.getByRole('region', { name: 'Incoming version' }).boundingBox()
      if (width >= 840) {
        expect(outgoing!.x).toBeLessThan(incoming!.x)
        expect(outgoing!.y).toBeCloseTo(incoming!.y, 0)
      } else {
        expect(outgoing!.y + outgoing!.height).toBeLessThanOrEqual(incoming!.y)
      }
    })
  }
})

for (const size of SIZES) {
  test.describe(`${size.width}×${size.height}`, () => {
    test.use({ viewport: size })

    test('no page scrolls sideways, and the board and an open note fit', async ({ page }) => {
      test.setTimeout(90_000)
      await seed(page, notes(8, (index) => `Body ${index} `.repeat(index + 1).trim()), { history: true })
      await expectNoSideScroll(page, 'Notes')
      const dialogOf = async () => {
        await page.locator('.note-card').first().click()
        const dialog = page.getByRole('dialog', { name: 'Note' })
        await expect(dialog).toBeVisible()
        return dialog
      }
      const dialog = await dialogOf()
      await expectNoSideScroll(page, 'an open note')
      const box = await dialog.boundingBox()
      if (size.width < 600) {
        expect(box).toEqual({ x: 0, y: 0, width: size.width, height: size.height })
      } else {
        // As task 37.9 built it: 600px, centered, 48px from the top.
        expect(box!.width).toBe(Math.min(600, size.width - 32))
        expect(box!.x).toBeCloseTo((size.width - box!.width) / 2, 0)
        expect(box!.y).toBeCloseTo(48, 0)
        // Wide and medium keep 240px cards.
        await page.keyboard.press('Escape')
        await expect(page.getByRole('dialog', { name: 'Note' })).toHaveCount(0)
        const widths = await page.locator('.board-pack .note-card').evaluateAll((cards) =>
          cards.map((card) => Math.round(card.getBoundingClientRect().width)),
        )
        for (const width of widths) expect(width).toBe(240)
      }
      await page.keyboard.press('Escape')

      for (const colorScheme of ['light', 'dark'] as const) {
        await setTheme(page, colorScheme)
        await expect(page.locator('.note-card')).toHaveCount(8)
        await shot(page, `board-${size.width}-${colorScheme}`)
        await dialogOf()
        await shot(page, `note-${size.width}-${colorScheme}`)
        await page.keyboard.press('Escape')
      }
      await page.evaluate(() => localStorage.removeItem('tracepad.theme'))
      await page.emulateMedia({ colorScheme: 'light' })

      await page.goto(`/history/${NOTE_ID}`)
      await expect(page.getByRole('list', { name: 'History' })).toBeVisible()
      await expectNoSideScroll(page, 'history')
      await page.goto(`/conflict/${NOTE_ID}`)
      await expect(page.getByRole('region', { name: 'Incoming version' })).toBeVisible()
      await expectNoSideScroll(page, 'conflicts')
      await page.goto('/login')
      await expect(page.getByRole('button', { name: 'Log in' })).toBeVisible()
      await expectNoSideScroll(page, 'login')
      await page.goto('/register')
      await expect(page.getByRole('button', { name: 'Create account' })).toBeVisible()
      await expectNoSideScroll(page, 'register')
    })
  })
}

test.describe('320px wide', () => {
  test.use({ viewport: { width: 320, height: 640 }, hasTouch: true, isMobile: true })

  test('nothing scrolls sideways', async ({ page }) => {
    await seed(page, notes(4), { history: true })
    await expectNoSideScroll(page, 'Notes')
    await page.locator('.note-card').first().tap()
    await expect(page.getByRole('dialog', { name: 'Note' })).toBeVisible()
    await expectNoSideScroll(page, 'an open note')
    const dialog = page.getByRole('dialog', { name: 'Note' })
    await dialog.getByRole('button', { name: 'More', exact: true }).tap()
    await dialog.getByRole('menuitem', { name: 'Colors' }).tap()
    await expectOnScreen(page, dialog.getByRole('group', { name: 'Colors' }), 'Color picker')
    await expectNoSideScroll(page, 'the color picker')
    await page.keyboard.press('Escape')
    await page.keyboard.press('Escape')
    for (const path of [`/history/${NOTE_ID}`, `/conflict/${NOTE_ID}`, '/login', '/register', '/trash', '/archive']) {
      await page.goto(path)
      await page.waitForLoadState('networkidle')
      await expectNoSideScroll(page, path)
    }
  })
})
