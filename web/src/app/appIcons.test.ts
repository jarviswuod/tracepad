import { readFileSync, readdirSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'

/** Task 37.1: the Tracepad icon pack is the tab icon, the iOS icon and the installed app's icons. */
const webDir = resolve(dirname(fileURLToPath(import.meta.url)), '../..')
const iconPackDir = resolve(webDir, '../Tracepad-icons')
const publicDir = join(webDir, 'public')

function head(): Document {
  const html = readFileSync(join(webDir, 'index.html'), 'utf8')
  return new DOMParser().parseFromString(html, 'text/html')
}

type Manifest = {
  name: string
  background_color: string
  theme_color: string
  icons: { src: string; sizes: string; purpose: string }[]
}

describe('index.html icons and colors', () => {
  it('points the tab icon at favicon.ico and favicon.svg, and iOS at apple-touch-icon.png', () => {
    const doc = head()
    expect(doc.querySelector('link[rel="icon"][href="/favicon.ico"]')?.getAttribute('sizes')).toBe('32x32')
    expect(doc.querySelector('link[rel="icon"][href="/favicon.svg"]')?.getAttribute('type')).toBe('image/svg+xml')
    expect(doc.querySelector('link[rel="apple-touch-icon"]')?.getAttribute('href')).toBe('/apple-touch-icon.png')
    expect(doc.querySelector('link[rel="manifest"]')?.getAttribute('href')).toBe('/manifest.webmanifest')
    expect(doc.title).toBe('Tracepad')
    expect(doc.querySelector('link[href="/icons/icon-192.png"]')).toBeNull()
  })

  it('has a light and a dark theme-color meta', () => {
    const metas = [...head().querySelectorAll('meta[name="theme-color"]')].map((meta) => [
      meta.getAttribute('media'),
      meta.getAttribute('content'),
    ])
    expect(metas).toEqual([
      ['(prefers-color-scheme: light)', '#FFFFFF'],
      ['(prefers-color-scheme: dark)', '#080D18'],
    ])
  })
})

describe('manifest.webmanifest', () => {
  const manifest = JSON.parse(readFileSync(join(publicDir, 'manifest.webmanifest'), 'utf8')) as Manifest

  it('opens on navy', () => {
    expect(manifest.name).toBe('Tracepad')
    expect(manifest.background_color).toBe('#080D18')
    expect(manifest.theme_color).toBe('#080D18')
  })

  it('lists the 192, 512 and maskable 512 icons', () => {
    expect(manifest.icons.map(({ src, sizes, purpose }) => [src, sizes, purpose])).toEqual([
      ['/icons/icon-192.png', '192x192', 'any'],
      ['/icons/icon-512.png', '512x512', 'any'],
      ['/icons/icon-maskable-512.png', '512x512', 'maskable'],
    ])
  })
})

describe('the icon files', () => {
  const same = (packName: string, publicName: string) =>
    expect(readFileSync(join(publicDir, publicName)).equals(readFileSync(join(iconPackDir, packName)))).toBe(true)

  it('copies the pack into public/, so the Vite starter favicon is gone', () => {
    same('icon.svg', 'favicon.svg')
    same('favicon.ico', 'favicon.ico')
    same('apple-touch-icon.png', 'apple-touch-icon.png')
    same('icon-192.png', 'icons/icon-192.png')
    same('icon-512.png', 'icons/icon-512.png')
    same('maskable-512.png', 'icons/icon-maskable-512.png')
  })

  it('removes the Vite starter sprite', () => {
    expect(readdirSync(publicDir)).not.toContain('icons.svg')
  })

  it('leaves no old navy #14213D in any SVG', () => {
    const svgs = [
      ...readdirSync(iconPackDir).map((name) => join(iconPackDir, name)),
      ...readdirSync(publicDir).map((name) => join(publicDir, name)),
    ].filter((path) => path.endsWith('.svg'))
    expect(svgs.length).toBeGreaterThan(5)
    for (const path of svgs) expect(readFileSync(path, 'utf8')).not.toMatch(/#14213D/i)
  })
})
