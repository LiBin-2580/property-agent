import { defineStore } from 'pinia'
import { ref } from 'vue'

export interface SessionUser {
  account: string
  roles: string[]
}

export const useAuthStore = defineStore('auth', () => {
  const user = ref<SessionUser | null>(null)

  function setUser(next: SessionUser | null) {
    user.value = next
  }

  return { user, setUser }
})
