import React, { useEffect, useState } from 'react'
import { motion } from 'framer-motion'
import { Send, Sparkles, Database, ShieldCheck, History, Trash2 } from 'lucide-react'
import { zipptoApi } from '../services/api'
import { PageHeader } from '../components/UiPrimitives'
import { EASE_ENTERPRISE } from '../components/MotionPrimitives'

const SUGGESTIONS = [
  'Is night delivery profitable?',
  'Which city has the worst night contribution margin?',
  'Did free delivery increase night orders?',
  'What is the night repeat rate?',
  'What are the biggest operational problems?',
  'Should Zippto continue midnight delivery?',
  'What is the most profitable hour?',
  'What happens if rider costs increase by 10%?',
]

const HISTORY_KEY = 'zippto-ai-query-history'

export default function AiAskPage() {
  const [messages, setMessages] = useState([
    {
      role: 'assistant',
      text: 'Ask any business question about Zippto Night Owl. Every figure I report is computed live from MySQL 8 via backend analytical services, with supporting metrics and API sources.',
      sources: [],
      supportingMetrics: [],
    },
  ])
  const [queryHistory, setQueryHistory] = useState(() => {
    try {
      return JSON.parse(localStorage.getItem(HISTORY_KEY) || '[]')
    } catch {
      return []
    }
  })
  const [input, setInput] = useState('')
  const [loading, setLoading] = useState(false)

  useEffect(() => {
    try {
      localStorage.setItem(HISTORY_KEY, JSON.stringify(queryHistory.slice(0, 12)))
    } catch {}
  }, [queryHistory])

  const send = async (text) => {
    const q = (text ?? input).trim()
    if (!q || loading) return
    setMessages(m => [...m, { role: 'user', text: q }])
    setInput('')
    setLoading(true)
    setQueryHistory(prev => [q, ...prev.filter(item => item !== q)].slice(0, 12))
    try {
      const res = await zipptoApi.askAi(q)
      setMessages(m => [...m, {
        role: 'assistant',
        text: res.answer,
        intent: res.intent,
        sources: res.dataSources || [],
        supportingMetrics: res.supportingMetrics || [],
      }])
    } catch (e) {
      setMessages(m => [...m, {
        role: 'assistant',
        text: `Error querying backend: ${e?.response?.data?.message || e.message}`,
        sources: [],
        supportingMetrics: [],
      }])
    } finally {
      setLoading(false)
    }
  }

  return (
    <div className="z-page-stack">
      <PageHeader
        title="AI Analytics — Ask the Data"
        subtitle="Deterministic SQL-backed natural language analytics — zero fabricated figures, transparent methodology"
        badge={
          <span className="z-badge z-badge-positive">
            <ShieldCheck className="h-3 w-3" /> Grounded in MySQL 8
          </span>
        }
      />

      <div className="flex flex-wrap gap-2">
        {SUGGESTIONS.map(s => (
          <motion.button
            key={s}
            whileTap={{ scale: 0.97 }}
            onClick={() => send(s)}
            className="z-btn z-btn-secondary"
            style={{ height: '30px' }}
          >
            {s}
          </motion.button>
        ))}
      </div>

      <div className="z-grid-12 items-start">
        {/* Chat Interface */}
        <div className="z-col-8">
          <div className="z-card flex flex-col p-0 overflow-hidden" style={{ height: '540px' }}>
            <div className="flex-1 overflow-y-auto p-5 space-y-4">
              {messages.map((m, idx) => (
                <motion.div
                  key={idx}
                  initial={{ opacity: 0, y: 6 }}
                  animate={{ opacity: 1, y: 0 }}
                  transition={{ duration: 0.2, ease: EASE_ENTERPRISE }}
                  className={`flex ${m.role === 'user' ? 'justify-end' : 'justify-start'}`}
                >
                  <div
                    className="max-w-[90%] rounded-lg px-4 py-3 text-xs sm:text-sm whitespace-pre-line leading-relaxed"
                    style={
                      m.role === 'user'
                        ? { backgroundColor: 'var(--accent-primary)', color: 'var(--accent-primary-text)' }
                        : { backgroundColor: 'var(--bg-primary)', color: 'var(--text-primary)', border: '1px solid var(--border-color)' }
                    }
                  >
                    {m.intent && (
                      <div className="mb-1.5">
                        <span className="z-badge z-badge-info">
                          <Sparkles className="h-2.5 w-2.5" /> {m.intent}
                        </span>
                      </div>
                    )}
                    <div>{m.text}</div>

                    {m.supportingMetrics && m.supportingMetrics.length > 0 && (
                      <div className="mt-3 grid grid-cols-2 sm:grid-cols-4 gap-2">
                        {m.supportingMetrics.map(sm => (
                          <div key={sm.label} className="rounded-lg px-2.5 py-1.5" style={{ backgroundColor: 'var(--bg-secondary)', border: '1px solid var(--border-color)' }}>
                            <div className="text-[10px] truncate" style={{ color: 'var(--text-secondary)' }}>{sm.label}</div>
                            <div className="text-xs font-bold tabular-nums mt-0.5">{sm.value}</div>
                          </div>
                        ))}
                      </div>
                    )}

                    {m.sources && m.sources.length > 0 && (
                      <div className="mt-2.5 pt-2 flex flex-wrap items-center gap-1.5 text-[10px]" style={{ borderTop: '1px solid var(--border-color)', color: 'var(--text-secondary)' }}>
                        <Database className="h-3 w-3" />
                        {m.sources.map(src => (
                          <code key={src} className="rounded px-1.5 py-0.5 z-mono" style={{ backgroundColor: 'var(--bg-secondary)', color: 'var(--accent-primary)', border: '1px solid var(--border-color)' }}>
                            {src}
                          </code>
                        ))}
                      </div>
                    )}
                  </div>
                </motion.div>
              ))}
              {loading && (
                <div className="flex justify-start">
                  <div className="rounded-lg px-4 py-3 text-xs" style={{ backgroundColor: 'var(--bg-primary)', color: 'var(--text-secondary)', border: '1px solid var(--border-color)' }}>
                    Querying MySQL 8 analytical views...
                  </div>
                </div>
              )}
            </div>

            <form
              onSubmit={e => { e.preventDefault(); send() }}
              className="p-3 flex items-center gap-2"
              style={{ borderTop: '1px solid var(--border-color)', backgroundColor: 'var(--bg-secondary)' }}
            >
              <input
                value={input}
                onChange={e => setInput(e.target.value)}
                placeholder="Ask about profitability, worst city, night repeat rate, experiment lift, or what-if scenarios..."
                className="z-input z-input-lg flex-1"
              />
              <motion.button
                type="submit"
                whileTap={{ scale: 0.96 }}
                disabled={loading || !input.trim()}
                className="z-btn z-btn-primary"
                style={{ height: '38px', padding: '0 1rem' }}
              >
                <Send className="h-4 w-4" /> Ask
              </motion.button>
            </form>
          </div>
        </div>

        {/* Query History Panel */}
        <div className="z-col-4">
          <div className="z-card space-y-3">
            <div className="flex items-center justify-between">
              <div className="flex items-center gap-2 z-card-title">
                <History className="h-4 w-4" style={{ color: 'var(--accent-primary)' }} />
                Recent Query History
              </div>
              {queryHistory.length > 0 && (
                <button
                  type="button"
                  onClick={() => setQueryHistory([])}
                  className="bg-transparent border-0 p-1 cursor-pointer inline-flex items-center gap-1 text-[11px]"
                  style={{ color: 'var(--text-muted)' }}
                  title="Clear query history"
                >
                  <Trash2 className="h-3 w-3" /> Clear
                </button>
              )}
            </div>
            {queryHistory.length === 0 ? (
              <p className="text-xs m-0" style={{ color: 'var(--text-secondary)' }}>
                Your recent analytical questions will appear here for quick one-click re-runs.
              </p>
            ) : (
              <div className="space-y-1.5 max-h-[440px] overflow-y-auto">
                {queryHistory.map((hq, idx) => (
                  <button
                    key={`${hq}-${idx}`}
                    onClick={() => send(hq)}
                    className="w-full text-left rounded-lg px-3 py-2 text-xs font-medium border-0 cursor-pointer transition"
                    style={{ backgroundColor: 'var(--bg-primary)', color: 'var(--text-primary)' }}
                    onMouseEnter={e => e.currentTarget.style.backgroundColor = 'var(--nav-hover-bg)'}
                    onMouseLeave={e => e.currentTarget.style.backgroundColor = 'var(--bg-primary)'}
                  >
                    {hq}
                  </button>
                ))}
              </div>
            )}
          </div>
        </div>
      </div>
    </div>
  )
}
