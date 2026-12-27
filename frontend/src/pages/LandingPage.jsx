import React, { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { motion } from 'framer-motion'
import {
  ArrowRight, FlaskConical, Calculator, MapPin, ShieldCheck,
  Sparkles, Moon, TrendingUp, BarChart3, CheckCircle2
} from 'lucide-react'
import { zipptoApi } from '../services/api'
import { StaggerGrid, StaggerItem, RevealSection, EASE_ENTERPRISE } from '../components/MotionPrimitives'
import { KpiCard } from '../components/UiPrimitives'
import { fmtNumber, fmtInr, fmtInrCompact, fmtPct } from '../utils/format'
import { prefetchRoute } from '../routes'

export default function LandingPage() {
  const [overview, setOverview] = useState(null)
  const [exp, setExp] = useState(null)
  const [health, setHealth] = useState(null)

  useEffect(() => {
    const controller = new AbortController()
    // Fire fast /api/health instead of heavy /api/data-quality/summary on initial landing load
    Promise.allSettled([
      zipptoApi.getOverview({ period: 'POST_LAUNCH' }, controller.signal),
      zipptoApi.getExperimentSummary(null, controller.signal),
      zipptoApi.getHealth(controller.signal),
    ]).then(([ovRes, expRes, healthRes]) => {
      if (controller.signal.aborted) return
      if (ovRes.status === 'fulfilled') setOverview(ovRes.value)
      if (expRes.status === 'fulfilled') setExp(expRes.value)
      if (healthRes.status === 'fulfilled') setHealth(healthRes.value)
    })
    return () => controller.abort()
  }, [])

  const nightOrdersPerUser = exp?.nightOrdersPerUser
  const hasLiveData = (overview?.totalDeliveredOrders || 0) > 0

  return (
    <div className="z-page-stack">
      {/* Restrained Enterprise Hero */}
      <section className="z-hero">
        <div className="z-hero-grid" />
        <div className="relative z-10 max-w-3xl">
          <motion.div
            initial={{ opacity: 0, y: 10 }}
            animate={{ opacity: 1, y: 0 }}
            transition={{ duration: 0.35, ease: EASE_ENTERPRISE }}
          >
            <span className="z-badge z-badge-info">
              <Moon className="h-3 w-3" /> Zippto Night Owl · Business Intelligence
            </span>
            <h1 className="z-hero-title">
              Understand the economics of midnight delivery.
            </h1>
            <p className="z-hero-desc">
              Evaluate 16 weeks of IST-normalized delivery operations across Bengaluru, Mumbai, Gurugram, and Hyderabad —
              reconciling store-night fixed burn, hourly rider payouts, parent-order refunds, and randomized free-delivery experimentation in one unified platform.
            </p>
          </motion.div>

          <motion.div
            initial={{ opacity: 0, y: 10 }}
            animate={{ opacity: 1, y: 0 }}
            transition={{ duration: 0.35, delay: 0.1, ease: EASE_ENTERPRISE }}
            className="mt-6 flex flex-wrap items-center gap-3"
          >
            <Link to="/dashboard" onMouseEnter={() => prefetchRoute('/dashboard')} onFocus={() => prefetchRoute('/dashboard')} className="z-btn z-btn-primary" style={{ height: '40px', padding: '0 1.25rem', fontSize: '0.8125rem' }}>
              Explore Analytics <ArrowRight className="h-4 w-4" />
            </Link>
            <Link to="/experiment" onMouseEnter={() => prefetchRoute('/experiment')} onFocus={() => prefetchRoute('/experiment')} className="z-btn z-btn-secondary" style={{ height: '40px', padding: '0 1.25rem', fontSize: '0.8125rem' }}>
              <FlaskConical className="h-4 w-4" /> View Experiment Results
            </Link>
          </motion.div>
        </div>
      </section>

      {/* Live API Telemetry Preview (Never Hardcoded) */}
      <StaggerGrid>
        <StaggerItem>
          <KpiCard
            title="Cleaned Delivered Orders"
            value={health?.deliveredOrdersLoaded ? fmtNumber(health.deliveredOrdersLoaded) : '—'}
            rawValue={health?.deliveredOrdersLoaded}
            formatter={v => fmtNumber(Math.round(v))}
            badge={health?.datasetReady ? 'MySQL 8 Live' : 'Pending'}
            badgeTone={health?.datasetReady ? 'positive' : 'warning'}
            subtitle="16 weeks deduplicated & IST-normalized"
            tooltip="Total cleaned DELIVERED orders across all 16 weeks after removing duplicates and QA test rows."
            icon={BarChart3}
          />
        </StaggerItem>
        <StaggerItem>
          <KpiCard
            title="Post-Launch Net GMV"
            value={hasLiveData ? fmtInrCompact(overview.netGmv) : '—'}
            rawValue={hasLiveData ? Number(overview.netGmv) : undefined}
            formatter={v => fmtInrCompact(v)}
            subtitle={hasLiveData ? `${fmtPct(overview.nightOrderSharePct)} night order share` : 'Connect MySQL to view'}
            tooltip="Gross GMV minus refunds linked back to parent order_id since 28 Sep 2026 00:00 IST."
            icon={TrendingUp}
          />
        </StaggerItem>
        <StaggerItem>
          <KpiCard
            title="Night CM / Order"
            value={hasLiveData ? fmtInr(overview.nightMarginPerOrder, 2) : '—'}
            rawValue={hasLiveData ? Number(overview.nightMarginPerOrder) : undefined}
            formatter={v => fmtInr(v, 2)}
            badge={hasLiveData ? (Number(overview.nightMarginPerOrder) < 0 ? 'Loss-Making' : 'Profitable') : undefined}
            badgeTone={hasLiveData && Number(overview.nightMarginPerOrder) < 0 ? 'negative' : 'positive'}
            subtitle="Fully loaded incl. ₹2,300/store-night"
            tooltip="Net Revenue (22%×(GMV−Discount)+Delivery Fee) minus rider, ₹7 packaging, and all store-night fixed costs."
            icon={Calculator}
          />
        </StaggerItem>
        <StaggerItem>
          <KpiCard
            title="Free-Delivery ITT Lift"
            value={nightOrdersPerUser ? `+${nightOrdersPerUser.relativeLiftPct}%` : '—'}
            badge={nightOrdersPerUser?.significant ? `p ${nightOrdersPerUser.pValueDisplay}` : undefined}
            badgeTone="info"
            subtitle={nightOrdersPerUser ? `${nightOrdersPerUser.treatmentMean} vs ${nightOrdersPerUser.controlMean} ord/user` : 'Intention-to-Treat'}
            tooltip="Intention-to-Treat lift in night orders per assigned user across all assigned customers."
            icon={FlaskConical}
          />
        </StaggerItem>
      </StaggerGrid>

      {/* Capabilities & Experiment Preview */}
      <RevealSection>
        <div className="z-grid-12">
          <div className="z-col-8">
            <div className="z-card h-full">
              <div className="z-card-header">
                <div>
                  <h2 className="z-section-title">Platform Capabilities</h2>
                  <p className="z-card-subtitle">End-to-end data engineering, financial modeling, and statistical inference</p>
                </div>
              </div>
              <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                {[
                  {
                    to: '/unit-economics',
                    icon: Calculator,
                    title: 'Unit Economics & What-If Simulator',
                    desc: 'Exact cost_sheet.json P&L, financial waterfall, hour-band break-even, and store-level margin.',
                  },
                  {
                    to: '/cities',
                    icon: MapPin,
                    title: 'City & Store Drill-Down',
                    desc: 'Compare Bengaluru, Mumbai, Gurugram, and Hyderabad across Net GMV, SLA, refunds, and night CM.',
                  },
                  {
                    to: '/data-quality',
                    icon: ShieldCheck,
                    title: 'Staged Cleaning & Audit Trail',
                    desc: 'Atomic CSV/JSON validation, UTC→IST conversion, deduplication, and parent-order refund linking.',
                  },
                  {
                    to: '/ai',
                    icon: Sparkles,
                    title: 'Grounded AI Analytics',
                    desc: 'Ask natural-language business questions backed deterministically by live MySQL analytical queries.',
                  },
                ].map(cap => {
                  const Icon = cap.icon
                  return (
                    <Link
                      key={cap.to}
                      to={cap.to}
                      className="rounded-lg p-4 transition block no-underline"
                      style={{ backgroundColor: 'var(--bg-primary)', border: '1px solid var(--border-color)', color: 'var(--text-primary)' }}
                    >
                      <div className="flex items-center gap-2.5">
                        <div className="z-kpi-icon"><Icon className="h-4 w-4" /></div>
                        <span className="text-xs font-semibold">{cap.title}</span>
                      </div>
                      <p className="mt-2 mb-0 text-xs leading-relaxed" style={{ color: 'var(--text-secondary)' }}>
                        {cap.desc}
                      </p>
                    </Link>
                  )
                })}
              </div>
            </div>
          </div>

          <div className="z-col-4">
            <div className="z-decision-panel h-full flex flex-col justify-between gap-4">
              <div>
                <span className="z-badge z-badge-cyan">Experiment &amp; BI Highlights</span>
                <h3 className="text-base font-bold text-white mt-3 mb-2">
                  Statistical Lift vs Unit Margin Trade-Off
                </h3>
                <ul className="space-y-2 text-xs text-slate-300 m-0 pl-0 list-none">
                  <li className="flex items-start gap-2">
                    <CheckCircle2 className="h-3.5 w-3.5 text-cyan-400 shrink-0 mt-0.5" />
                    <span>Intention-to-Treat denominator includes all assigned users (zero-order users retained).</span>
                  </li>
                  <li className="flex items-start gap-2">
                    <CheckCircle2 className="h-3.5 w-3.5 text-cyan-400 shrink-0 mt-0.5" />
                    <span>Store-night fixed costs (₹2,300/night) cover every night-enabled store-night.</span>
                  </li>
                  <li className="flex items-start gap-2">
                    <CheckCircle2 className="h-3.5 w-3.5 text-cyan-400 shrink-0 mt-0.5" />
                    <span>All 12 business questions &amp; CSV/PDF exports reconcile 1:1 with MySQL 8 SQL.</span>
                  </li>
                </ul>
              </div>
              <Link to="/reports" className="z-btn z-btn-primary w-full">
                View All 12 Business Questions <ArrowRight className="h-3.5 w-3.5" />
              </Link>
            </div>
          </div>
        </div>
      </RevealSection>

      {/* Footer */}
      <footer className="z-footer">
        <div>
          <strong style={{ color: 'var(--text-primary)' }}>Zippto Night Owl</strong> · Business Intelligence &amp; Experimentation Platform
        </div>
        <div className="flex items-center gap-4 flex-wrap">
          <span>IST Normalized (+05:30)</span>
          <span>Spring Boot 3.3.5 + MySQL 8</span>
          <Link to="/dashboard" className="font-semibold no-underline" style={{ color: 'var(--accent-primary)' }}>
            Open Dashboard →
          </Link>
        </div>
      </footer>
    </div>
  )
}
