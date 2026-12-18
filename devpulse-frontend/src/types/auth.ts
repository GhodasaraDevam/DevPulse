export interface AuthUser {
  id: string
  fullName: string
  email: string
}

export interface AuthResponse {
  accessToken: string
  tokenType: string
  expiresIn: number
  user: AuthUser
}

export interface LoginRequest {
  email: string
  password: string
}

export interface RegisterRequest {
  fullName: string
  email: string
  password: string
}

export interface ApiErrorPayload {
  error?: string
  message?: string
  details?: Record<string, string> | string
}

export interface NormalizedApiError {
  status: number | null
  code: string
  message: string
  fieldErrors: Record<string, string>
}
