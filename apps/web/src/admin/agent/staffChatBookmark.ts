/** Session-scoped locators only. Content is always read again with the current staff identity. */
export type ChatBookmark = {
  conversationId: string
  completed: string[]
  activeTurnId: string
  pendingKey: string
}

const storageKey = 'finance-chat:locators:v1'
const uuid = /^[\da-f]{8}(?:-[\da-f]{4}){3}-[\da-f]{12}$/i

/** An earlier client stored its outstanding key by actor, without a login-instance binding. */
export function legacyChatReceipt(scope: string, remove = false): string {
  const key = 'finance-chat:pending:' + scope
  try {
    const receipt = window.sessionStorage.getItem(key)
    if (remove) window.sessionStorage.removeItem(key)
    return receipt && uuid.test(receipt) ? receipt : ''
  } catch { return '' }
}

export function forgetChatBookmark() {
  try { window.sessionStorage.removeItem(storageKey) } catch { /* Private browsing. */ }
}

export function loadChatBookmark(scope: string, session: string): ChatBookmark | undefined {
  try {
    const raw = window.sessionStorage.getItem(storageKey)
    if (!raw) return
    const data = raw.length < 3000 && JSON.parse(raw)
    const validId = (value: unknown): value is string => typeof value === 'string' && (!value || uuid.test(value))
    if (data && data.scope === scope && data.session === session && validId(data.conversationId)
      && validId(data.pendingKey) && validId(data.activeTurnId) && Array.isArray(data.completed)
      && data.completed.length <= 3 && data.completed.every((id: unknown) => typeof id === 'string' && uuid.test(id))) {
      return {conversationId: data.conversationId, completed: [...new Set<string>(data.completed)],
        activeTurnId: data.activeTurnId, pendingKey: data.pendingKey}
    }
  } catch { /* Ignore corrupt or unavailable tab storage. */ }
  forgetChatBookmark()
}

export function saveChatBookmark(scope: string, session: string, entry: ChatBookmark) {
  if (!scope || !session || (!entry.pendingKey && !entry.conversationId)) {
    forgetChatBookmark()
    return
  }
  try {
    window.sessionStorage.setItem(storageKey, JSON.stringify({scope, session, ...entry}))
  } catch { /* The active page still has its in-memory locators. */ }
}
