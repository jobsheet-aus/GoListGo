export type OnlineList = {
  id: string
  name: string
  kind: string
  role: string
  position: number
}

export type OnlineItemSnapshot = {
  id: string
  list_id: string
  description: string
  quantity: number | null
  completed: boolean
  position: number
  created_at: string
  updated_at: string
  deleted_at: string | null
}

export type OnlineListSnapshot = {
  id: string
  owner_id: string
  name: string
  kind: string
  created_at: string
  updated_at: string
  deleted_at: string | null
}

export type ListSyncSnapshot = {
  state: string
  list_id?: string
  list?: OnlineListSnapshot
  items?: OnlineItemSnapshot[]
  deleted_at?: string
  removed_at?: string
}
