export type NotificationType =
  | 'ISSUE_ASSIGNED'
  | 'ISSUE_COMMENTED'
  | 'SPRINT_STARTED'
  | 'SPRINT_COMPLETED'

export type NotificationResourceType = 'ISSUE' | 'SPRINT'

export interface NotificationResponse {
  id: string
  workspaceId: string | null
  notificationType: NotificationType
  title: string
  message: string
  resourceType: NotificationResourceType
  resourceId: string
  isRead: boolean
  readAt: string | null
  createdAt: string
}

export interface NotificationPageResponse {
  content: NotificationResponse[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  first: boolean
  last: boolean
}

export interface UnreadCountResponse {
  unreadCount: number
}

export interface NotificationListParams {
  page?: number
  size?: number
  unreadOnly?: boolean
}
