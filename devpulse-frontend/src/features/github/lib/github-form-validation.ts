import type { ConnectGitHubRepositoryRequest } from '@/types/github'

export interface ConnectGitHubFormValues {
  githubRepositoryId: string
  ownerLogin: string
  repositoryName: string
  htmlUrl: string
  defaultBranch: string
  installationId: string
}

export interface ConnectGitHubFieldErrors {
  githubRepositoryId?: string
  ownerLogin?: string
  repositoryName?: string
  htmlUrl?: string
  defaultBranch?: string
  installationId?: string
}

export const GITHUB_REPOSITORY_URL_REGEX =
  /^https:\/\/github\.com\/([A-Za-z0-9_.-]+)\/([A-Za-z0-9_.-]+)\/?$/

function parsePositiveInteger(raw: string): number | null {
  const trimmed = raw.trim()
  if (!/^\d+$/.test(trimmed)) {
    return null
  }
  const parsed = Number(trimmed)
  if (!Number.isSafeInteger(parsed) || parsed <= 0) {
    return null
  }
  return parsed
}

export function validateConnectGitHubForm(values: ConnectGitHubFormValues): {
  errors: ConnectGitHubFieldErrors
  payload: ConnectGitHubRepositoryRequest | null
} {
  const errors: ConnectGitHubFieldErrors = {}

  const parsedRepoId = parsePositiveInteger(values.githubRepositoryId)
  if (!values.githubRepositoryId.trim()) {
    errors.githubRepositoryId = 'GitHub repository ID is required'
  } else if (parsedRepoId === null) {
    errors.githubRepositoryId = 'GitHub repository ID must be a positive integer'
  }

  const ownerLogin = values.ownerLogin.trim()
  if (!ownerLogin) {
    errors.ownerLogin = 'Owner login is required'
  } else if (ownerLogin.length > 255) {
    errors.ownerLogin = 'Owner login must not exceed 255 characters'
  }

  const repositoryName = values.repositoryName.trim()
  if (!repositoryName) {
    errors.repositoryName = 'Repository name is required'
  } else if (repositoryName.length > 255) {
    errors.repositoryName = 'Repository name must not exceed 255 characters'
  }

  const htmlUrl = values.htmlUrl.trim()
  if (!htmlUrl) {
    errors.htmlUrl = 'Repository URL is required'
  } else if (htmlUrl.length > 1000) {
    errors.htmlUrl = 'Repository URL must not exceed 1000 characters'
  } else {
    const match = GITHUB_REPOSITORY_URL_REGEX.exec(htmlUrl)
    if (!match) {
      errors.htmlUrl = 'Repository URL must match https://github.com/<owner>/<repo>'
    } else if (ownerLogin && repositoryName) {
      const [, urlOwner, urlRepo] = match
      if (urlOwner !== ownerLogin || urlRepo !== repositoryName) {
        errors.htmlUrl =
          'Repository URL owner and name must match the entered owner login and repository name'
      }
    }
  }

  const defaultBranch = values.defaultBranch.trim()
  if (defaultBranch.length > 255) {
    errors.defaultBranch = 'Default branch must not exceed 255 characters'
  }

  const installationIdRaw = values.installationId.trim()
  let parsedInstallationId: number | undefined
  if (installationIdRaw) {
    const parsed = parsePositiveInteger(installationIdRaw)
    if (parsed === null) {
      errors.installationId = 'Installation ID must be a positive integer'
    } else {
      parsedInstallationId = parsed
    }
  }

  if (Object.keys(errors).length > 0 || parsedRepoId === null) {
    return { errors, payload: null }
  }

  const payload: ConnectGitHubRepositoryRequest = {
    githubRepositoryId: parsedRepoId,
    ownerLogin,
    repositoryName,
    htmlUrl,
    ...(defaultBranch ? { defaultBranch } : {}),
    ...(parsedInstallationId !== undefined ? { installationId: parsedInstallationId } : {}),
  }

  return { errors, payload }
}
