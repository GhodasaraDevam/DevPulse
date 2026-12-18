import assert from 'node:assert/strict'
import { after, before, describe, it } from 'node:test'
import React from 'react'
import { renderToStaticMarkup } from 'react-dom/server'
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import path from 'node:path'
import { pathToFileURL } from 'node:url'
import { MemoryRouter } from 'react-router-dom'
import { rolldown } from 'rolldown'

interface PolishModules {
  Breadcrumbs: React.ComponentType<{ items: Array<{ label: string; href?: string }> }>
  Topbar: React.ComponentType<{
    breadcrumbs: Array<{ label: string; href?: string }>
    onOpenMobileMenu: () => void
  }>
  NotFoundPage: React.ComponentType
  WorkspaceOverviewPage: React.ComponentType
  WorkspaceSettingsPage: React.ComponentType
  ProjectsPage: React.ComponentType
  ProjectDetailPage: React.ComponentType
  IssuesPage: React.ComponentType
  LoginPage: React.ComponentType
  RegisterPage: React.ComponentType
  Card: React.ComponentType<React.HTMLAttributes<HTMLDivElement>>
  CardHeader: React.ComponentType<React.HTMLAttributes<HTMLDivElement>>
  CardTitle: React.ComponentType<
    React.HTMLAttributes<HTMLHeadingElement> & { as?: 'h1' | 'h2' | 'h3' }
  >
  EmptyState: React.ComponentType<{
    icon: React.ComponentType<{ className?: string }>
    title: string
    description: string
    headingLevel?: 'h1' | 'h2' | 'h3'
  }>
  setStubState: (next: {
    workspaceError?: boolean
    projectError?: boolean
    projectsEmpty?: boolean
  }) => void
}

let mods: PolishModules
let tempDir: string | null = null

async function loadPolishModules(): Promise<PolishModules> {
  const cacheRoot = path.join(process.cwd(), 'node_modules/.cache')
  mkdirSync(cacheRoot, { recursive: true })
  tempDir = mkdtempSync(path.join(cacheRoot, 'ui-polish-test-'))

  const entryFile = path.join(tempDir, 'entry.ts')
  const breadcrumbsPath = new URL('../src/components/shared/breadcrumbs.tsx', import.meta.url).pathname
  const topbarPath = new URL('../src/components/layout/topbar.tsx', import.meta.url).pathname
  const notFoundPath = new URL('../src/components/shared/not-found-page.tsx', import.meta.url).pathname
  const overviewPath = new URL(
    '../src/features/workspace/workspace-overview-page.tsx',
    import.meta.url,
  ).pathname
  const wsSettingsPath = new URL(
    '../src/features/workspace/workspace-settings-page.tsx',
    import.meta.url,
  ).pathname
  const projectsPath = new URL('../src/features/projects/projects-page.tsx', import.meta.url).pathname
  const projectDetailPath = new URL(
    '../src/features/projects/project-detail-page.tsx',
    import.meta.url,
  ).pathname
  const issuesPath = new URL('../src/features/issues/issues-page.tsx', import.meta.url).pathname
  const loginPath = new URL('../src/features/auth/login-page.tsx', import.meta.url).pathname
  const registerPath = new URL('../src/features/auth/register-page.tsx', import.meta.url).pathname
  const cardPath = new URL('../src/components/ui/card.tsx', import.meta.url).pathname
  const emptyStatePath = new URL('../src/components/ui/empty-state.tsx', import.meta.url).pathname

  writeFileSync(
    entryFile,
    [
      `export { Breadcrumbs } from ${JSON.stringify(breadcrumbsPath)}`,
      `export { Topbar } from ${JSON.stringify(topbarPath)}`,
      `export { NotFoundPage } from ${JSON.stringify(notFoundPath)}`,
      `export { WorkspaceOverviewPage } from ${JSON.stringify(overviewPath)}`,
      `export { WorkspaceSettingsPage } from ${JSON.stringify(wsSettingsPath)}`,
      `export { ProjectsPage } from ${JSON.stringify(projectsPath)}`,
      `export { ProjectDetailPage } from ${JSON.stringify(projectDetailPath)}`,
      `export { IssuesPage } from ${JSON.stringify(issuesPath)}`,
      `export { LoginPage } from ${JSON.stringify(loginPath)}`,
      `export { RegisterPage } from ${JSON.stringify(registerPath)}`,
      `export { Card, CardHeader, CardTitle } from ${JSON.stringify(cardPath)}`,
      `export { EmptyState } from ${JSON.stringify(emptyStatePath)}`,
      `export { setStubState } from 'virtual:stub-state'`,
    ].join('\n'),
    'utf8',
  )

  const stubStateId = '\0stub-state'
  const stubAuthId = '\0stub-auth'
  const stubBellId = '\0stub-bell'
  const stubActiveWsId = '\0stub-active-ws'
  const stubWorkspacesId = '\0stub-workspaces'
  const stubProjectsId = '\0stub-projects'
  const stubIssuesId = '\0stub-issues'

  const bundle = await rolldown({
    input: entryFile,
    external: [
      'react',
      'react/jsx-runtime',
      'react-dom',
      'react-router-dom',
      'lucide-react',
      'clsx',
      'tailwind-merge',
      'class-variance-authority',
      'date-fns',
    ],
    plugins: [
      {
        name: 'stub-app-hooks',
        resolveId(source) {
          if (source === 'virtual:stub-state') return stubStateId
          if (source === '@/features/auth/hooks/use-auth') return stubAuthId
          if (source === '@/features/notifications/components/notification-bell-menu') {
            return stubBellId
          }
          if (source === '@/features/workspace/hooks/use-active-workspace') return stubActiveWsId
          if (source === '@/features/workspace/hooks/use-workspaces') return stubWorkspacesId
          if (source === '@/features/projects/hooks/use-projects') return stubProjectsId
          if (source === '@/features/issues/hooks/use-issues') return stubIssuesId
          return null
        },
        load(id) {
          if (id === stubStateId) {
            return `export const stubState = {
              workspaceError: false,
              projectError: false,
              projectsEmpty: false,
            }
            export function setStubState(next) {
              Object.assign(stubState, { workspaceError: false, projectError: false, projectsEmpty: false }, next)
            }`
          }
          if (id === stubAuthId) {
            return `export function useAuth() {
              return {
                user: { id: 'u-1', fullName: 'QA User', email: 'qa@devpulse.dev' },
                login: async () => {},
                register: async () => {},
                logout: async () => {},
              }
            }`
          }
          if (id === stubBellId) {
            return `import React from 'react'
            export function NotificationBellMenu() {
              return React.createElement('button', { type: 'button', 'aria-label': 'Notifications' }, 'Bell')
            }`
          }
          if (id === stubActiveWsId) {
            return `import { stubState } from 'virtual:stub-state'
            export function useActiveWorkspace() {
              if (stubState.workspaceError) {
                return {
                  workspaceId: null,
                  workspace: null,
                  isLoading: false,
                  isFetching: false,
                  isError: true,
                  error: { status: 404, message: 'Workspace not found' },
                  refetch: () => {},
                }
              }
              return {
                workspaceId: 'ws-1',
                workspace: {
                  id: 'ws-1',
                  name: 'QA Verification Workspace With A Very Long Name',
                  slug: 'qa-ws',
                  description: 'Workspace description',
                  role: 'ADMIN',
                  createdAt: '2026-01-01T00:00:00.000Z',
                  updatedAt: '2026-01-02T00:00:00.000Z',
                },
                isLoading: false,
                isFetching: false,
                isError: false,
                error: null,
                refetch: () => {},
              }
            }`
          }
          if (id === stubWorkspacesId) {
            return `const noop = () => ({ mutateAsync: async () => {}, isPending: false, isError: false, error: null, reset: () => {} })
            export function useWorkspacesQuery() {
              return { data: [], isLoading: false, isFetching: false, isError: false, error: null, refetch: () => {} }
            }
            export function useWorkspaceMembersQuery() {
              return { data: [], isLoading: false, isFetching: false, isError: false, error: null, refetch: () => {} }
            }
            export const useUpdateWorkspaceMutation = noop
            export const useDeleteWorkspaceMutation = noop
            export const useAddWorkspaceMemberMutation = noop
            export const useUpdateWorkspaceMemberRoleMutation = noop
            export const useRemoveWorkspaceMemberMutation = noop`
          }
          if (id === stubProjectsId) {
            return `import { stubState } from 'virtual:stub-state'
            const noop = () => ({ mutateAsync: async () => {}, isPending: false, isError: false, error: null, reset: () => {} })
            export function useProjectsQuery() {
              return {
                data: stubState.projectsEmpty
                  ? []
                  : [{ id: 'proj-1', name: 'Core API', key: 'CORE', status: 'ACTIVE', description: 'API', createdAt: '2026-01-01T00:00:00.000Z', updatedAt: '2026-01-02T00:00:00.000Z' }],
                isLoading: false,
                isFetching: false,
                isError: false,
                error: null,
                refetch: () => {},
              }
            }
            export function useProjectQuery() {
              if (stubState.projectError) {
                return {
                  data: null,
                  isLoading: false,
                  isFetching: false,
                  isError: true,
                  error: { response: { status: 404, data: { message: 'Not found' } } },
                  refetch: () => {},
                }
              }
              return {
                data: { id: 'proj-1', name: 'Core API', key: 'CORE', status: 'ACTIVE', description: 'API', createdAt: '2026-01-01T00:00:00.000Z', updatedAt: '2026-01-02T00:00:00.000Z' },
                isLoading: false,
                isFetching: false,
                isError: false,
                error: null,
                refetch: () => {},
              }
            }
            export const useCreateProjectMutation = noop
            export const useUpdateProjectMutation = noop
            export const useUpdateProjectStatusMutation = noop
            export const useDeleteProjectMutation = noop`
          }
          if (id === stubIssuesId) {
            return `const noop = () => ({ mutateAsync: async () => {}, isPending: false, isError: false, error: null, reset: () => {} })
            export function useIssuesQuery() {
              return {
                data: { content: [], totalElements: 0, totalPages: 0, number: 0, size: 20 },
                isLoading: false,
                isFetching: false,
                isError: false,
                error: null,
                refetch: () => {},
              }
            }
            export function useIssueQuery() {
              return { data: null, isLoading: false, isFetching: false, isError: false, error: null, refetch: () => {} }
            }
            export function useIssueActivitiesQuery() {
              return { data: { content: [], totalElements: 0, totalPages: 0 }, isLoading: false, isFetching: false, isError: false, error: null, refetch: () => {} }
            }
            export function useIssueCommentsQuery() {
              return { data: { content: [], totalElements: 0, totalPages: 0 }, isLoading: false, isFetching: false, isError: false, error: null, refetch: () => {} }
            }
            export const useCreateIssueMutation = noop
            export const useUpdateIssueMutation = noop
            export const useUpdateIssueStatusMutation = noop
            export const useCreateCommentMutation = noop
            export const useUpdateCommentMutation = noop
            export const useDeleteCommentMutation = noop`
          }
          return null
        },
      },
    ],
  })

  try {
    const { output } = await bundle.generate({ format: 'esm' })
    const outFile = path.join(tempDir, 'polish-bundle.mjs')
    writeFileSync(outFile, output[0].code, 'utf8')
    return (await import(pathToFileURL(outFile).href)) as PolishModules
  } finally {
    await bundle.close()
  }
}

function assertNoNestedButtonInAnchor(html: string, label: string) {
  assert.ok(
    !/<a\b[^>]*>(?:(?!<\/a>)[\s\S])*?<button\b/.test(html),
    `${label}: Link must not contain a nested button`,
  )
  assert.ok(
    !/<button\b[^>]*>(?:(?!<\/button>)[\s\S])*?<a\b/.test(html),
    `${label}: Button must not contain a nested link`,
  )
}

function extractHeadings(html: string): Array<{ tag: string; text: string }> {
  return [...html.matchAll(/<(h[1-6])\b[^>]*>([^<]*)<\/\1>/g)].map((m) => ({
    tag: m[1],
    text: m[2],
  }))
}

describe('UI accessibility & responsive polish (Phase 16.8E2 + 16.8E2R)', () => {
  before(async () => {
    mods = await loadPolishModules()
  })

  after(() => {
    if (tempDir) {
      rmSync(tempDir, { recursive: true, force: true })
      tempDir = null
    }
  })

  it('truncates long breadcrumb workspace names visually while preserving full accessible text and Topbar control separation', () => {
    const { Topbar } = mods
    const longWorkspaceName = 'QA Verification Workspace With An Extremely Long Name 2026-12-07'

    const html = renderToStaticMarkup(
      React.createElement(
        MemoryRouter,
        null,
        React.createElement(Topbar, {
          breadcrumbs: [
            { label: 'Workspaces', href: '/workspaces' },
            { label: longWorkspaceName, href: '/workspaces/ws-1/overview' },
            { label: 'Overview' },
          ],
          onOpenMobileMenu: () => {},
        }),
      ),
    )

    assert.match(html, /class="[^"]*\bmin-w-0\b[^"]*\bflex-1\b[^"]*"/)
    assert.match(html, /class="[^"]*\bflex\b[^"]*\bshrink-0\b[^"]*"/)
    assert.match(html, /<nav aria-label="Breadcrumb" class="[^"]*\bmin-w-0\b[^"]*\boverflow-hidden\b/)
    assert.ok(html.includes(`title="${longWorkspaceName}"`))
    assert.ok(html.includes(`>${longWorkspaceName}</a>`))
    assert.match(html, /class="[^"]*\bmin-w-0\b[^"]*\btruncate\b[^"]*"[^>]*>Overview<\/span>/)
    assert.ok(html.includes('aria-label="Notifications"'))
    assert.ok(html.includes('aria-label="User menu"'))
  })

  it('renders NotFoundPage with an h1 heading and a single non-nested workspace link', () => {
    const { NotFoundPage } = mods
    const html = renderToStaticMarkup(
      React.createElement(MemoryRouter, null, React.createElement(NotFoundPage)),
    )

    assert.deepEqual(extractHeadings(html), [{ tag: 'h1', text: 'Page not found' }])
    assert.match(html, /<a[^>]*href="\/workspaces"[^>]*>Go to workspaces<\/a>/)
    assertNoNestedButtonInAnchor(html, 'NotFoundPage')
  })

  it('renders LoginPage and RegisterPage with meaningful h1 headings without altering card styling', () => {
    const { LoginPage, RegisterPage } = mods

    const loginHtml = renderToStaticMarkup(
      React.createElement(MemoryRouter, null, React.createElement(LoginPage)),
    )
    assert.deepEqual(extractHeadings(loginHtml), [{ tag: 'h1', text: 'Sign in to DevPulse' }])

    const registerHtml = renderToStaticMarkup(
      React.createElement(MemoryRouter, null, React.createElement(RegisterPage)),
    )
    assert.deepEqual(extractHeadings(registerHtml), [{ tag: 'h1', text: 'Create your account' }])
  })

  it('renders WorkspaceOverviewPage without nested Link/Button elements and with sequential h1 -> h2 -> h3 headings', () => {
    const { WorkspaceOverviewPage, setStubState } = mods
    setStubState({})
    const html = renderToStaticMarkup(
      React.createElement(MemoryRouter, null, React.createElement(WorkspaceOverviewPage)),
    )

    assertNoNestedButtonInAnchor(html, 'WorkspaceOverviewPage')
    assert.match(html, /href="\/workspaces\/ws-1\/settings"[^>]*>[\s\S]*?Settings<\/a>/)
    assert.match(html, /href="\/workspaces"[^>]*>[\s\S]*?All workspaces<\/a>/)
    assert.deepEqual(extractHeadings(html), [
      { tag: 'h1', text: 'QA Verification Workspace With A Very Long Name' },
      { tag: 'h2', text: 'Workspace Details' },
      { tag: 'h2', text: 'Members' },
      { tag: 'h3', text: 'No members found' },
    ])
  })

  it('renders WorkspaceSettingsPage with non-nested navigation links and sequential headings', () => {
    const { WorkspaceSettingsPage, setStubState } = mods
    setStubState({})
    const html = renderToStaticMarkup(
      React.createElement(MemoryRouter, null, React.createElement(WorkspaceSettingsPage)),
    )

    assertNoNestedButtonInAnchor(html, 'WorkspaceSettingsPage')
    assert.match(html, /href="\/workspaces\/ws-1\/overview"[^>]*>[\s\S]*?Back to overview<\/a>/)
    assert.deepEqual(extractHeadings(html), [
      { tag: 'h1', text: 'Workspace Settings' },
      { tag: 'h2', text: 'General Settings' },
      { tag: 'h2', text: 'Members' },
      { tag: 'h3', text: 'No members found' },
      { tag: 'h2', text: 'Danger Zone' },
    ])

    setStubState({ workspaceError: true })
    const errorHtml = renderToStaticMarkup(
      React.createElement(MemoryRouter, null, React.createElement(WorkspaceSettingsPage)),
    )
    assertNoNestedButtonInAnchor(errorHtml, 'WorkspaceSettingsPage (error)')
    assert.match(errorHtml, /href="\/workspaces"[^>]*>[\s\S]*?Back to workspaces<\/a>/)
    assert.match(errorHtml, /href="\/workspaces"[^>]*>All workspaces<\/a>/)
  })

  it('renders ProjectsPage, ProjectDetailPage, and IssuesPage without nested Link/Button elements and with valid headings', () => {
    const { ProjectsPage, ProjectDetailPage, IssuesPage, setStubState } = mods

    setStubState({ workspaceError: true })
    const projectsErrHtml = renderToStaticMarkup(
      React.createElement(MemoryRouter, null, React.createElement(ProjectsPage)),
    )
    assertNoNestedButtonInAnchor(projectsErrHtml, 'ProjectsPage (error)')
    assert.match(projectsErrHtml, /href="\/workspaces"[^>]*>[\s\S]*?Back to workspaces<\/a>/)

    setStubState({ projectError: true })
    const projectDetailErrHtml = renderToStaticMarkup(
      React.createElement(MemoryRouter, null, React.createElement(ProjectDetailPage)),
    )
    assertNoNestedButtonInAnchor(projectDetailErrHtml, 'ProjectDetailPage (404)')
    assert.match(projectDetailErrHtml, /href="\/workspaces\/ws-1\/projects"[^>]*>[\s\S]*?Back to projects<\/a>/)

    setStubState({ projectsEmpty: true })
    const issuesEmptyHtml = renderToStaticMarkup(
      React.createElement(MemoryRouter, null, React.createElement(IssuesPage)),
    )
    assertNoNestedButtonInAnchor(issuesEmptyHtml, 'IssuesPage (empty projects)')
    assert.match(issuesEmptyHtml, /href="\/workspaces\/ws-1\/projects"[^>]*>Go to projects<\/a>/)
    assert.deepEqual(extractHeadings(issuesEmptyHtml), [
      { tag: 'h1', text: 'Issues' },
      { tag: 'h2', text: 'No projects in this workspace' },
    ])
  })

  it('renders CardTitle as h2 by default (with optional as prop) and EmptyState as h2 by default', () => {
    const { Card, CardHeader, CardTitle, EmptyState } = mods
    const DummyIcon = () => React.createElement('svg')

    const cardHtml = renderToStaticMarkup(
      React.createElement(
        Card,
        null,
        React.createElement(CardHeader, null, React.createElement(CardTitle, null, 'Section')),
      ),
    )
    assert.match(cardHtml, /<h2[^>]*>Section<\/h2>/)

    const emptyDefaultHtml = renderToStaticMarkup(
      React.createElement(EmptyState, {
        icon: DummyIcon,
        title: 'Nothing here',
        description: 'Empty description',
      }),
    )
    assert.match(emptyDefaultHtml, /<h2[^>]*>Nothing here<\/h2>/)
  })
})
