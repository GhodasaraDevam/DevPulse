import { Compass } from 'lucide-react'
import { Link } from 'react-router-dom'
import { EmptyState } from '@/components/ui'
import { buttonVariants } from '@/components/ui/button-variants'

export function NotFoundPage() {
  return (
    <div className="flex min-h-screen items-center justify-center bg-slate-50 px-4">
      <div className="w-full max-w-md">
        <EmptyState
          icon={Compass}
          headingLevel="h1"
          title="Page not found"
          description="The route you requested does not exist in DevPulse."
          action={
            <Link to="/workspaces" className={buttonVariants()}>
              Go to workspaces
            </Link>
          }
        />
      </div>
    </div>
  )
}
