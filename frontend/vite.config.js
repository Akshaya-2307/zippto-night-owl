import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

const proxyConfig = {
  '/api': {
    target: process.env.VITE_BACKEND_URL || 'http://localhost:8085',
    changeOrigin: true,
  },
}

export default defineConfig({
  plugins: [react()],
  build: {
    rollupOptions: {
      output: {
        manualChunks: {
          'react-vendor': ['react', 'react-dom', 'react-router-dom'],
          'charts-vendor': ['recharts'],
          'motion-vendor': ['framer-motion'],
          'icons-vendor': ['lucide-react'],
          'network-vendor': ['axios'],
        },
      },
    },
  },
  server: {
    port: 5173,
    proxy: proxyConfig,
  },
  preview: {
    port: 4173,
    proxy: proxyConfig,
  },
})
