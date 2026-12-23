/* 用户 store */
import { defineStore } from 'pinia'
import { authApi } from '@/api'

export const useUserStore = defineStore('user', {
  state: () => ({
    token: localStorage.getItem('library_token') || '',
    user: JSON.parse(localStorage.getItem('library_user') || 'null'),
  }),
  getters: {
    isLoggedIn: (state) => !!state.token,
    userType: (state) => state.user?.userType,
    isStudent: (state) => state.user?.userType === 2,
    isTeacher: (state) => state.user?.userType === 1,
    // 管理侧口径：管理员（3）与超级管理（4，演示后门）均可操作管理端页面
    // 角色码 3 管理员、4 超级管理（演示后门）均属管理侧
    isAdmin: (state) => state.user?.userType >= 3,
  },
  actions: {
    async login({ username, password }) {
      const data = await authApi.login({ username, password })
      this.token = data.token
      this.user = data.user
      localStorage.setItem('library_token', data.token)
      localStorage.setItem('library_user', JSON.stringify(data.user))
      return data
    },
    logout() {
      this.token = ''
      this.user = null
      localStorage.removeItem('library_token')
      localStorage.removeItem('library_user')
    },
  },
})
