import { type ClassValue, clsx } from 'clsx'
import { twMerge } from 'tailwind-merge'

/**
 * Merges Tailwind CSS classes safely with conditional class support.
 */
export function cn(...inputs: ClassValue[]): string {
  return twMerge(clsx(inputs))
}

/**
 * Extracts up to two uppercase initials from a display name.
 */
export function getInitials(fullName: string | null | undefined, fallback = 'U'): string {
  const trimmed = fullName?.trim()
  if (!trimmed) return fallback
  const parts = trimmed.split(/\s+/)
  if (parts.length === 1) {
    return (parts[0] ?? fallback).slice(0, 2).toUpperCase() || fallback
  }
  const first = parts[0]?.[0] ?? ''
  const last = parts[parts.length - 1]?.[0] ?? ''
  return `${first}${last}`.toUpperCase() || fallback
}
