import { readdirSync, readFileSync } from 'node:fs'
import { dirname, join, relative, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'

const srcDir = resolve(dirname(fileURLToPath(import.meta.url)), '..')

function filesUnder(dir: string): string[] {
  return readdirSync(dir, { withFileTypes: true }).flatMap((entry) => {
    const path = join(dir, entry.name)
    return entry.isDirectory() ? filesUnder(path) : [path]
  })
}

const files = filesUnder(srcDir).map((path) => relative(srcDir, path).replaceAll('\\', '/'))
const HEX = /#[0-9a-fA-F]{3,8}\b/g
const RGB = /\brgba?\(/g

function offenders(paths: string[], patterns: RegExp[]) {
  return paths.flatMap((path) => {
    const text = readFileSync(join(srcDir, path), 'utf8')
    return text
      .split('\n')
      .map((line, index) => ({ line, index }))
      .filter(({ line }) => patterns.some((pattern) => line.match(pattern)))
      .map(({ line, index }) => `${path}:${index + 1}: ${line.trim()}`)
  })
}

describe('colors come from theme.css', () => {
  it('leaves no hex, rgb( or rgba( in any stylesheet but theme.css', () => {
    const sheets = files.filter((path) => path.endsWith('.css') && path !== 'ui/theme.css')
    expect(sheets.length).toBeGreaterThan(10)
    expect(offenders(sheets, [HEX, RGB])).toEqual([])
  })

  // theme.ts holds the browser bar colors for the theme-color metas; theme.test.tsx ties them to --tp-bg.
  it('leaves no hex color in a .ts or .tsx file but colors.ts and theme.ts', () => {
    const code = files.filter(
      (path) =>
        /\.tsx?$/.test(path) &&
        !/\.(test|spec)\.tsx?$/.test(path) &&
        !path.startsWith('test/') &&
        path !== 'features/labels/colors.ts' &&
        path !== 'ui/theme.ts',
    )
    expect(code.length).toBeGreaterThan(10)
    expect(offenders(code, [HEX])).toEqual([])
  })

  it('uses the Tracepad font everywhere a font family is set', () => {
    const sheets = files.filter((path) => path.endsWith('.css') && path !== 'ui/theme.css')
    expect(offenders(sheets, [/font-family:(?!\s*var\(--tp-font\))/g])).toEqual([])
  })
})
