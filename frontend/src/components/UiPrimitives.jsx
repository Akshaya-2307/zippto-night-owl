import React, { useState } from 'react'
import { motion, AnimatePresence } from 'framer-motion'
import { Database, RefreshCw, Info } from 'lucide-react'
import { AnimatedNumber, EASE_ENTERPRISE } from './MotionPrimitives'

export function KpiCard({
  title,
  value,
  rawValue,
  formatter,
  subtitle,
  badge,
  badgeTone = 'neutral',
  icon: Icon,
  tooltip,
}) {
  const [tipOpen, setTipOpen] = useState(false)

  const toneClass = {
    neutral: 'z-badge-neutral',
    positive: 'z-badge-positive',
    negative: 'z-badge-negative',
    warning: 'z-badge-warning',
    info: 'z-badge-info',
    cyan: 'z-badge-cyan',
  }[badgeTone] || 'z-badge-neutral'

  return (
    <div className="z-kpi-card">
      <div>
        <div className="z-kpi-top">
          <div className="flex items-center gap-1.5 min-w-0">
            <span className="z-kpi-label truncate">{title}</span>
            {tooltip && (
              <div
                className="z-tooltip-box"
                onMouseEnter={() => setTipOpen(true)}
                onMouseLeave={() => setTipOpen(false)}
              >
                <button
                  type="button"
                  aria-label={`Calculation note for ${title}`}
                  onClick={() => setTipOpen(t => !t)}
                  className="bg-transparent border-0 p-0 cursor-pointer inline-flex items-center"
                  style={{ color: 'var(--text-muted)' }}
                >
                  <Info className="h-3 w-3" />
                </button>
                <AnimatePresence>
                  {tipOpen && (
                    <motion.div
                      initial={{ opacity: 0, y: 4, scale: 0.97 }}
                      animate={{ opacity: 1, y: 0, scale: 1 }}
                      exit={{ opacity: 0, y: 4, scale: 0.97 }}
                      transition={{ duration: 0.15 }}
                      className="z-tooltip-popover"
                    >
                      {tooltip}
                    </motion.div>
                  )}
                </AnimatePresence>
              </div>
            )}
          </div>
          {Icon && (
            <div className="z-kpi-icon">
              <Icon className="h-3.5 w-3.5" />
            </div>
          )}
        </div>

        <div className="z-kpi-metric-row">
          <span className="z-kpi-value">
            {rawValue !== undefined && formatter ? (
              <AnimatedNumber value={rawValue} formatter={formatter} />
            ) : (
              value
            )}
          </span>
          {badge && <span className={`z-badge ${toneClass}`}>{badge}</span>}
        </div>
      </div>
      {subtitle && <p className="z-kpi-sub mt-auto pt-2.5 mb-0">{subtitle}</p>}
    </div>
  )
}

export function ChartCard({ title, subtitle, action, children, className = '' }) {
  return (
    <section className={`z-card print-break-avoid ${className}`}>
      <div className="z-card-header">
        <div>
          <h3 className="z-card-title">{title}</h3>
          {subtitle && <p className="z-card-subtitle">{subtitle}</p>}
        </div>
        {action}
      </div>
      {children}
    </section>
  )
}

export function LoadingState({ label = 'Loading live MySQL 8 analytics...' }) {
  return (
    <div className="z-page-stack" aria-busy="true" aria-label={label}>
      <div className="flex items-center justify-between gap-3">
        <div className="space-y-2">
          <div className="z-skeleton h-6 w-56" />
          <div className="z-skeleton h-3.5 w-80 max-w-full" />
        </div>
        <span className="text-xs font-medium" style={{ color: 'var(--text-muted)' }}>{label}</span>
      </div>
      <div className="z-grid-12">
        {[1, 2, 3, 4].map(i => (
          <div key={i} className="z-col-3 z-kpi-card space-y-3">
            <div className="z-skeleton h-3 w-24" />
            <div className="z-skeleton h-7 w-32" />
            <div className="z-skeleton h-3 w-36" />
          </div>
        ))}
      </div>
      <div className="z-grid-12">
        <div className="z-col-6 z-card h-72"><div className="z-skeleton h-full w-full" /></div>
        <div className="z-col-6 z-card h-72"><div className="z-skeleton h-full w-full" /></div>
      </div>
    </div>
  )
}

export function EmptyState({ title = 'No matching analytics records', description, actionLabel, onAction }) {
  return (
    <motion.div
      initial={{ opacity: 0, scale: 0.99 }}
      animate={{ opacity: 1, scale: 1 }}
      transition={{ duration: 0.25 }}
      className="z-empty-state"
    >
      <div className="mx-auto flex h-10 w-10 items-center justify-center rounded-lg" style={{ background: 'var(--bg-tertiary)', color: 'var(--text-secondary)' }}>
        <Database className="h-5 w-5" />
      </div>
      <h4 className="z-card-title mt-3">{title}</h4>
      {description && (
        <p className="z-card-subtitle mt-1 max-w-md mx-auto">{description}</p>
      )}
      {onAction && (
        <button onClick={onAction} className="z-btn z-btn-primary mt-4">
          <RefreshCw className="h-3.5 w-3.5" /> {actionLabel || 'Reset Filters'}
        </button>
      )}
    </motion.div>
  )
}

export function ErrorState({ message, onRetry }) {
  return (
    <div className="z-error-banner">
      <h4 className="text-sm font-semibold m-0">Unable to load data from backend</h4>
      <p className="mt-1 text-xs opacity-90 mb-0">
        {message || 'Ensure Spring Boot backend (port 8085) and MySQL 8 are running.'}
      </p>
      {onRetry && (
        <button onClick={onRetry} className="z-btn z-btn-danger mt-3">
          Retry Request
        </button>
      )}
    </div>
  )
}

export function SectionSkeleton({ height = '240px', label = 'Loading chart...' }) {
  return (
    <div className="flex flex-col justify-center gap-2" style={{ height }} aria-busy="true" aria-label={label}>
      <div className="z-skeleton h-full w-full rounded" />
    </div>
  )
}

export function PageHeader({ title, subtitle, badge, action }) {
  return (
    <div className="z-page-header">
      <div>
        <div className="flex items-center gap-2.5 flex-wrap">
          <h1 className="z-page-title">{title}</h1>
          {badge}
        </div>
        {subtitle && <p className="z-page-subtitle">{subtitle}</p>}
      </div>
      {action}
    </div>
  )
}
