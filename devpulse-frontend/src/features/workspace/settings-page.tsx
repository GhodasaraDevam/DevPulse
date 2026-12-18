import { Settings } from 'lucide-react'
import { PageHeader } from '@/components/shared/page-header'
import { EmptyState } from '@/components/ui'

export function SettingsPage() {
  return (
    <div className="space-y-6">
      <PageHeader
        title="Settings"
        description="Manage your profile, workspace preferences, and GitHub integration settings."
      />

      <EmptyState
        icon={Settings}
        title="Settings foundation"
        description="Account, notification preferences, and integration controls will be wired in upcoming milestones."
      />
    </div>
  )
}
