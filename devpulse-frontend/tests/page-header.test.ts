import assert from 'node:assert/strict'
import { after, before, describe, it } from 'node:test'
import React from 'react'
import { renderToStaticMarkup } from 'react-dom/server'
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import path from 'node:path'
import { pathToFileURL } from 'node:url'
import { rolldown } from 'rolldown'

interface PageHeaderModule {
  PageHeader: React.ComponentType<{
    title: string
    description?: string
    actions?: React.ReactNode
    className?: string
  }>
}

let pageHeaderMod: PageHeaderModule
let tempDir: string | null = null

async function loadPageHeaderModule(): Promise<PageHeaderModule> {
  const bundle = await rolldown({
    input: new URL('../src/components/shared/page-header.tsx', import.meta.url).pathname,
    external: ['react', 'react/jsx-runtime', 'clsx', 'tailwind-merge'],
  })
  try {
    const { output } = await bundle.generate({ format: 'esm' })
    const cacheRoot = path.join(process.cwd(), 'node_modules/.cache')
    mkdirSync(cacheRoot, { recursive: true })
    tempDir = mkdtempSync(path.join(cacheRoot, 'page-header-test-'))
    const outFile = path.join(tempDir, 'page-header.mjs')
    writeFileSync(outFile, output[0].code, 'utf8')
    return (await import(pathToFileURL(outFile).href)) as PageHeaderModule
  } finally {
    await bundle.close()
  }
}

describe('PageHeader responsive overflow remediation (Phase 16.8E1)', () => {
  before(async () => {
    pageHeaderMod = await loadPageHeaderModule()
  })

  after(() => {
    if (tempDir) {
      rmSync(tempDir, { recursive: true, force: true })
      tempDir = null
    }
  })

  it('applies min-w-0 and break-words so long unbroken descriptions and titles wrap without horizontal overflow', () => {
    const { PageHeader } = pageHeaderMod
    const longUnbrokenTitle = 'Workspace_' + 'X'.repeat(160)
    const longUnbrokenDescription = 'https://example.com/' + 'a'.repeat(240)

    const html = renderToStaticMarkup(
      React.createElement(PageHeader, {
        title: longUnbrokenTitle,
        description: longUnbrokenDescription,
        actions: React.createElement('button', { type: 'button' }, 'Settings'),
      }),
    )

    assert.match(html, /class="[^"]*\bmin-w-0\b[^"]*\bsm:flex-row\b/)
    assert.match(html, /<div class="[^"]*\bmin-w-0\b[^"]*\bspace-y-1\b[^"]*\bsm:flex-1\b/)
    assert.match(html, /<h1 class="[^"]*\bbreak-words\b[^"]*">/)
    assert.match(html, /<p class="[^"]*\bbreak-words\b[^"]*">/)
    assert.ok(html.includes(longUnbrokenTitle))
    assert.ok(html.includes(longUnbrokenDescription))
  })

  it('preserves normal title and description layout and omits description when not provided', () => {
    const { PageHeader } = pageHeaderMod
    const withDesc = renderToStaticMarkup(
      React.createElement(PageHeader, {
        title: 'Workspace Overview',
        description: 'Track projects, sprints, and team velocity.',
      }),
    )

    assert.match(
      withDesc,
      /<h1 class="[^"]*text-xl font-semibold tracking-tight text-slate-900[^"]*">Workspace Overview<\/h1>/,
    )
    assert.match(
      withDesc,
      /<p class="[^"]*text-sm text-slate-500[^"]*">Track projects, sprints, and team velocity\.<\/p>/,
    )

    const withoutDesc = renderToStaticMarkup(
      React.createElement(PageHeader, {
        title: 'Workspace Overview',
      }),
    )
    assert.ok(!withoutDesc.includes('<p '))
  })

  it('keeps action controls wrapped and non-shrinking on wider viewports', () => {
    const { PageHeader } = pageHeaderMod
    const html = renderToStaticMarkup(
      React.createElement(PageHeader, {
        title: 'DevPulse Core',
        description: 'Normal workspace description',
        actions: React.createElement(
          'div',
          { className: 'flex flex-wrap items-center gap-2' },
          React.createElement('span', null, 'ADMIN'),
          React.createElement('button', { type: 'button' }, 'Settings'),
          React.createElement('button', { type: 'button' }, 'All workspaces'),
        ),
      }),
    )

    assert.match(html, /<div class="[^"]*\bflex-wrap\b[^"]*\bsm:shrink-0\b[^"]*">/)
    assert.ok(html.includes('ADMIN'))
    assert.ok(html.includes('Settings'))
    assert.ok(html.includes('All workspaces'))
  })
})
