import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

// /api 代理到后端（admin 启动器 8080）
export default defineConfig({
  plugins: [vue()],
  build: {
    rollupOptions: {
      output: {
        // 导览按需加载。模型和科室布局调整时，浏览器可沿用已缓存的 Three.js。
        manualChunks(id) {
          if (id.endsWith('/three/build/three.core.js')) return 'three-core'
          if (id.includes('/node_modules/three/')) return 'three-renderer'
        }
      }
    }
  },
  server: {
    port: 5173,
    proxy: {
      '/api': {
        target: 'http://localhost:8080',
        changeOrigin: true
      }
    }
  }
})
