import React, { createContext, useCallback, useContext, useState } from 'react'
import { motion, AnimatePresence } from 'framer-motion'
import { CheckCircle2, AlertCircle, Info, X } from 'lucide-react'
import { EASE_ENTERPRISE } from '../components/MotionPrimitives'

const ToastContext = createContext(null)

export function ToastProvider({ children }) {
  const [toasts, setToasts] = useState([])

  const dismiss = useCallback((id) => {
    setToasts(prev => prev.filter(t => t.id !== id))
  }, [])

  const notify = useCallback((message, type = 'info', duration = 4500) => {
    const id = `${Date.now()}-${Math.random().toString(36).slice(2, 7)}`
    setToasts(prev => [...prev, { id, message, type }])
    if (duration > 0) {
      setTimeout(() => dismiss(id), duration)
    }
  }, [dismiss])

  return (
    <ToastContext.Provider value={{ notify, dismiss }}>
      {children}
      <div className="fixed bottom-4 right-4 z-50 flex flex-col gap-2 max-w-sm w-full pointer-events-none no-print">
        <AnimatePresence>
          {toasts.map(t => (
            <motion.div
              key={t.id}
              initial={{ opacity: 0, y: 12, scale: 0.96 }}
              animate={{ opacity: 1, y: 0, scale: 1 }}
              exit={{ opacity: 0, y: 8, scale: 0.96 }}
              transition={{ duration: 0.2, ease: EASE_ENTERPRISE }}
              className="pointer-events-auto flex items-start gap-2.5 rounded-lg px-3.5 py-2.5 text-xs"
              style={{
                backgroundColor: 'var(--bg-elevated)',
                color: 'var(--text-primary)',
                border: `1px solid ${
                  t.type === 'success' ? 'var(--color-success)' : t.type === 'error' ? 'var(--color-danger)' : 'var(--border-color)'
                }`,
                boxShadow: 'var(--shadow-md)',
              }}
            >
              {t.type === 'success' && <CheckCircle2 className="h-4 w-4 shrink-0 mt-0.5" style={{ color: 'var(--color-success)' }} />}
              {t.type === 'error' && <AlertCircle className="h-4 w-4 shrink-0 mt-0.5" style={{ color: 'var(--color-danger)' }} />}
              {t.type === 'info' && <Info className="h-4 w-4 shrink-0 mt-0.5" style={{ color: 'var(--accent-primary)' }} />}
              <span className="flex-1 font-medium leading-relaxed">{t.message}</span>
              <button
                onClick={() => dismiss(t.id)}
                className="bg-transparent border-0 cursor-pointer opacity-60 hover:opacity-100"
                style={{ color: 'var(--text-secondary)' }}
              >
                <X className="h-3.5 w-3.5" />
              </button>
            </motion.div>
          ))}
        </AnimatePresence>
      </div>
    </ToastContext.Provider>
  )
}

export function useToast() {
  return useContext(ToastContext)
}
