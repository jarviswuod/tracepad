import { expect, test } from '@playwright/test'

/** Task 37.1: the Tracepad icons are served, precached for offline use, and drawn in the primary navy. */
const files = ['/favicon.svg', '/favicon.ico', '/apple-touch-icon.png']

test('serves the tab, iOS and manifest icons, also offline after the first visit', async ({ page, context }) => {
  test.setTimeout(60_000)
  await page.goto('/')
  const manifest = (await (await page.request.get('/manifest.webmanifest')).json()) as { icons: { src: string }[] }
  const all = [...files, ...manifest.icons.map((icon) => icon.src)]
  for (const path of all) {
    const response = await page.request.get(path)
    expect(response.status(), path).toBe(200)
  }
  await page.waitForFunction(async (paths) => {
    const registration = await navigator.serviceWorker.ready
    if (registration.active?.state !== 'activated') return false
    for (const path of paths) {
      if (!(await caches.match(path, { ignoreSearch: true }))) return false
    }
    return true
  }, all)
  await context.setOffline(true)
  await page.reload()
  const offline = await page.evaluate(async (paths) => {
    const statuses: Record<string, number> = {}
    for (const path of paths) statuses[path] = (await fetch(path)).status
    return statuses
  }, all)
  for (const path of all) expect(offline[path], path).toBe(200)
})

test('draws the icon-512 tile in the primary navy #080D18', async ({ page }) => {
  await page.goto('/')
  const color = await page.evaluate(async () => {
    const image = new Image()
    image.src = '/icons/icon-512.png'
    await image.decode()
    const canvas = document.createElement('canvas')
    canvas.width = image.width
    canvas.height = image.height
    const context = canvas.getContext('2d')!
    context.drawImage(image, 0, 0)
    const [r, g, b] = context.getImageData(60, 256, 1, 1).data
    return [r, g, b].map((part) => part.toString(16).padStart(2, '0')).join('').toUpperCase()
  })
  expect(color).toBe('080D18')
})
