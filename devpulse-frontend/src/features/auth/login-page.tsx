import { Activity, AlertCircle } from 'lucide-react'
import { useState, type FormEvent } from 'react'
import { Link, useLocation, useNavigate } from 'react-router-dom'
import {
  Button,
  Card,
  CardContent,
  CardDescription,
  CardHeader,
  CardTitle,
  Input,
} from '@/components/ui'
import { useAuth } from '@/features/auth/hooks/use-auth'
import { resolvePostLoginRedirect } from '@/features/auth/lib/login-redirect'
import { normalizeApiError } from '@/lib/api-error'

interface LoginFieldErrors {
  email?: string
  password?: string
}

const EMAIL_REGEX = /^[^\s@]+@[^\s@]+\.[^\s@]+$/

function validateLogin(email: string, password: string): LoginFieldErrors {
  const errors: LoginFieldErrors = {}
  const trimmedEmail = email.trim()

  if (!trimmedEmail) {
    errors.email = 'Email is required'
  } else if (!EMAIL_REGEX.test(trimmedEmail)) {
    errors.email = 'Email format is invalid'
  }

  if (!password) {
    errors.password = 'Password is required'
  }

  return errors
}

export function LoginPage() {
  const { login } = useAuth()
  const navigate = useNavigate()
  const location = useLocation()

  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [fieldErrors, setFieldErrors] = useState<LoginFieldErrors>({})
  const [serverError, setServerError] = useState<string | null>(null)
  const [isSubmitting, setIsSubmitting] = useState(false)

  const handleSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (isSubmitting) return

    const validationErrors = validateLogin(email, password)
    if (Object.keys(validationErrors).length > 0) {
      setFieldErrors(validationErrors)
      setServerError(null)
      return
    }

    setFieldErrors({})
    setServerError(null)
    setIsSubmitting(true)

    try {
      await login({ email: email.trim(), password })
      navigate(resolvePostLoginRedirect(location.state), { replace: true })
    } catch (error) {
      const normalized = normalizeApiError(error)
      if (Object.keys(normalized.fieldErrors).length > 0) {
        setFieldErrors({
          email: normalized.fieldErrors.email,
          password: normalized.fieldErrors.password,
        })
      }
      setServerError(normalized.message)
    } finally {
      setIsSubmitting(false)
    }
  }

  return (
    <div className="flex min-h-screen flex-col items-center justify-center bg-slate-50 px-4 py-12">
      <div className="mb-6 flex items-center gap-2.5">
        <span className="flex h-8 w-8 items-center justify-center rounded-lg bg-indigo-600 text-white shadow-xs">
          <Activity className="h-4 w-4" aria-hidden="true" />
        </span>
        <span className="text-base font-semibold tracking-tight text-slate-900">DevPulse</span>
      </div>

      <Card className="w-full max-w-sm">
        <CardHeader>
          <CardTitle as="h1" className="text-base">Sign in to DevPulse</CardTitle>
          <CardDescription>Enter your work email and password to continue.</CardDescription>
        </CardHeader>
        <CardContent>
          <form onSubmit={handleSubmit} noValidate className="space-y-4">
            {serverError && (
              <div
                role="alert"
                className="flex items-start gap-2 rounded-md border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700"
              >
                <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                <span>{serverError}</span>
              </div>
            )}

            <div className="space-y-1.5">
              <label htmlFor="login-email" className="block text-xs font-medium text-slate-700">
                Work email
              </label>
              <Input
                id="login-email"
                type="email"
                autoComplete="email"
                placeholder="engineer@company.com"
                value={email}
                onChange={(e) => setEmail(e.target.value)}
                error={fieldErrors.email}
                disabled={isSubmitting}
              />
            </div>

            <div className="space-y-1.5">
              <label htmlFor="login-password" className="block text-xs font-medium text-slate-700">
                Password
              </label>
              <Input
                id="login-password"
                type="password"
                autoComplete="current-password"
                placeholder="••••••••"
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                error={fieldErrors.password}
                disabled={isSubmitting}
              />
            </div>

            <Button type="submit" className="w-full" isLoading={isSubmitting} disabled={isSubmitting}>
              {isSubmitting ? 'Signing in...' : 'Sign in'}
            </Button>
          </form>

          <div className="mt-5 flex items-center justify-between border-t border-slate-100 pt-4 text-xs text-slate-500">
            <span>Need an account?</span>
            <Link to="/register" className="font-medium text-indigo-600 hover:text-indigo-700">
              Create account
            </Link>
          </div>
        </CardContent>
      </Card>
    </div>
  )
}
