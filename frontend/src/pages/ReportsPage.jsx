import React, { useEffect, useState } from 'react'
import { motion } from 'framer-motion'
import {
  ResponsiveContainer, ComposedChart, Line, Area, XAxis, YAxis, CartesianGrid, Tooltip, Legend
} from 'recharts'
import { Download, Printer, ChevronDown, ChevronUp, FileSpreadsheet } from 'lucide-react'
import { zipptoApi, isAbortError } from '../services/api'
import { useToast } from '../context/ToastContext'
import { ChartCard, LoadingState, ErrorState, PageHeader } from '../components/UiPrimitives'
import { DataTable } from '../components/DataTable'
import { EASE_ENTERPRISE } from '../components/MotionPrimitives'
import { fmtNumber, fmtInr, fmtInrCompact, fmtPct } from '../utils/format'

const REPORT_TABS = [
  { id: 'executive', label: 'Executive Summary', csvType: 'executive' },
  { id: 'business', label: 'Business Performance', csvType: 'business' },
  { id: 'cities', label: 'City Comparison', csvType: 'cities' },
  { id: 'unit-economics', label: 'Unit Economics', csvType: 'unit-economics' },
  { id: 'experiment', label: 'Experiment Results', csvType: 'experiment' },
  { id: 'data-quality', label: 'Data Quality', csvType: 'data-quality' },
  { id: 'questions', label: '12 Business Questions', csvType: 'questions' },
  { id: 'forecast', label: '4-Week Forecast', csvType: null },
]

export default function ReportsPage() {
  const { notify } = useToast()
  const [bundle, setBundle] = useState(null)
  const [forecast, setForecast] = useState(null)
  const [expanded, setExpanded] = useState(null)
  const [tab, setTab] = useState('executive')
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState(null)

  const load = async (signal) => {
    setLoading(true); setError(null)
    try {
      const [b, f] = await Promise.all([
        zipptoApi.getReportsSummary(signal),
        zipptoApi.getNightForecast(null, signal),
      ])
      if (signal?.aborted) return
      setBundle(b); setForecast(f)
    } catch (e) {
      if (isAbortError(e)) return
      setError(e?.response?.data?.message || e.message)
    } finally {
      if (!signal?.aborted) setLoading(false)
    }
  }

  useEffect(() => {
    const controller = new AbortController()
    load(controller.signal)
    return () => controller.abort()
  }, [])

  if (loading) return <LoadingState />
  if (error) return <ErrorState message={error} onRetry={() => load()} />

  const questions = bundle?.questions || []
  const ov = bundle?.executiveOverview || {}
  const nvd = bundle?.nightVsDay || {}
  const cities = bundle?.cityComparison || []
  const ue = bundle?.unitEconomics || {}
  const exp = bundle?.experimentSummary || {}
  const expCities = bundle?.experimentByCity || []
  const dq = bundle?.dataQualitySummary || {}
  const dqLogs = bundle?.cleaningLogs || []

  const activeTabMeta = REPORT_TABS.find(t => t.id === tab)

  return (
    <div className="z-page-stack">
      <PageHeader
        title="Reports, Exports & 12 Business Questions"
        subtitle="Unified SQL-verified reporting suite with synchronized CSV exports and print-ready PDF generation"
        action={
          <div className="flex items-center gap-2 flex-wrap no-print">
            {activeTabMeta?.csvType && (
              <a
                href={zipptoApi.exportReportCsvUrl(activeTabMeta.csvType)}
                onClick={() => notify(`Downloading ${activeTabMeta.label} CSV...`, 'success')}
                className="z-btn z-btn-secondary"
              >
                <Download className="h-3.5 w-3.5" /> Export {activeTabMeta.label} CSV
              </a>
            )}
            <a
              href={zipptoApi.exportReportCsvUrl('questions')}
              onClick={() => notify('Downloading 12 Business Questions CSV...', 'success')}
              className="z-btn z-btn-secondary"
            >
              <FileSpreadsheet className="h-3.5 w-3.5" /> 12 Qs CSV
            </a>
            <motion.button whileTap={{ scale: 0.97 }} onClick={() => window.print()} className="z-btn z-btn-primary">
              <Printer className="h-3.5 w-3.5" /> Print / Export PDF
            </motion.button>
          </div>
        }
      />

      <div className="z-tabs no-print">
        {REPORT_TABS.map(t => {
          const isActive = tab === t.id
          return (
            <button
              key={t.id}
              onClick={() => setTab(t.id)}
              className={`z-tab relative ${isActive ? 'active' : ''}`}
              style={isActive ? { backgroundColor: 'transparent', color: 'var(--accent-primary-text)' } : undefined}
            >
              {isActive && (
                <motion.span
                  layoutId="z-report-tab-bg"
                  transition={{ duration: 0.22, ease: EASE_ENTERPRISE }}
                  className="absolute inset-0 rounded-md"
                  style={{ backgroundColor: 'var(--accent-primary)', zIndex: 0 }}
                />
              )}
              <span className="relative z-10">{t.label}</span>
            </button>
          )
        })}
      </div>

      {tab === 'executive' && (
        <div className="z-card max-w-4xl space-y-5">
          <div className="flex items-start justify-between gap-3 pb-4" style={{ borderBottom: '1px solid var(--border-color)' }}>
            <div>
              <div className="z-kpi-label" style={{ color: 'var(--accent-primary)' }}>
                Executive Decision Memo &amp; Summary Report
              </div>
              <h2 className="z-page-title mt-1">Zippto Night Owl: 8-Week Post-Launch Review</h2>
              <p className="z-page-subtitle">Generated directly from cleaned, IST-normalized MySQL 8 tables (28 Sep – 22 Nov 2026 IST)</p>
            </div>
            <span className="z-badge z-badge-positive">Verified Live</span>
          </div>

          <div className="grid grid-cols-2 sm:grid-cols-4 gap-3">
            <SummaryBox label="Post-Launch Orders" value={fmtNumber(ov.totalDeliveredOrders)} />
            <SummaryBox label="Net GMV" value={fmtInrCompact(ov.netGmv)} />
            <SummaryBox label="Night CM / Order" value={fmtInr(ov.nightMarginPerOrder, 2)} />
            <SummaryBox label="Night Repeat Rate" value={fmtPct(ov.nightRepeatRatePct)} />
          </div>

          <div className="space-y-3 text-sm leading-relaxed" style={{ color: 'var(--text-secondary)' }}>
            <div>
              <h3 className="z-section-title">1. Executive Decision</h3>
              <p className="mt-1 mb-0">
                <strong style={{ color: 'var(--text-primary)' }}>Restructure &amp; Reprice — Discontinue unconditional ₹0 night delivery, do NOT shut down all night operations.</strong>{' '}
                Night Owl generated {fmtNumber(ov.nightOrders)} orders ({fmtPct(ov.nightOrderSharePct)} share) with {fmtPct(ov.nightRepeatRatePct)} repeat rate,
                but incurs {fmtInr(ov.nightMarginPerOrder, 2)}/order fully-loaded due to ₹2,300/store-night fixed burn and ₹58/order rider cost.
              </p>
            </div>
            <div>
              <h3 className="z-section-title">2. Recommended Action Plan</h3>
              <ol className="list-decimal pl-5 mt-1.5 space-y-1 text-xs mb-0">
                <li>End unconditional ₹0 night delivery; test free delivery only above a higher minimum basket size.</li>
                <li>Restrict low-density 02:00–04:00 IST operating windows while preserving profitable 00:00–01:00 IST service.</li>
                <li>Consolidate night-enabled stores in Hyderabad and Gurugram to improve orders per store-night.</li>
                <li>Address the night refund rate gap ({nvd?.segments?.[0]?.refundRatePct}% night vs {nvd?.segments?.[1]?.refundRatePct}% day).</li>
              </ol>
            </div>
          </div>
        </div>
      )}

      {tab === 'business' && (
        <ChartCard title="Business Performance Report (Night vs Day Since Launch)" subtitle="Exact operational & revenue breakdown matching CSV export">
          <DataTable
            rowKey="segment"
            rows={nvd?.segments || []}
            columns={[
              { key: 'segment', label: 'Segment', cellClass: 'font-semibold' },
              { key: 'orders', label: 'Orders', align: 'right', render: s => fmtNumber(s.orders) },
              { key: 'orderSharePct', label: 'Share %', align: 'right', render: s => fmtPct(s.orderSharePct) },
              { key: 'grossGmv', label: 'Gross GMV', align: 'right', render: s => fmtInr(s.grossGmv) },
              { key: 'netGmv', label: 'Net GMV', align: 'right', render: s => fmtInr(s.netGmv) },
              { key: 'netRevenue', label: 'Net Revenue', align: 'right', render: s => fmtInr(s.netRevenue) },
              { key: 'aov', label: 'AOV', align: 'right', render: s => fmtInr(s.aov, 2) },
              { key: 'onTimePct', label: 'On-Time %', align: 'right', render: s => fmtPct(s.onTimePct) },
              { key: 'refundRatePct', label: 'Refund %', align: 'right', render: s => fmtPct(s.refundRatePct) },
              { key: 'repeatRatePct', label: 'Repeat %', align: 'right', render: s => fmtPct(s.repeatRatePct) },
            ]}
          />
        </ChartCard>
      )}

      {tab === 'cities' && (
        <ChartCard title="City Comparison Report" subtitle="All 4 cities ranked by Net GMV with full unit economics">
          <DataTable
            rowKey="city"
            rows={cities}
            columns={[
              { key: 'rank', label: 'Rank', render: c => `#${c.rank}` },
              { key: 'city', label: 'City', cellClass: 'font-semibold' },
              { key: 'orders', label: 'Orders', align: 'right', render: c => fmtNumber(c.orders) },
              { key: 'nightOrderSharePct', label: 'Night Share', align: 'right', render: c => fmtPct(c.nightOrderSharePct) },
              { key: 'netGmv', label: 'Net GMV', align: 'right', cellClass: 'font-medium', render: c => fmtInr(c.netGmv) },
              { key: 'netRevenue', label: 'Net Revenue', align: 'right', render: c => fmtInr(c.netRevenue) },
              { key: 'nightContributionMargin', label: 'Night CM', align: 'right', style: () => ({ color: 'var(--color-danger)' }), render: c => fmtInr(c.nightContributionMargin) },
              { key: 'nightMarginPerOrder', label: 'Night CM/Ord', align: 'right', cellClass: 'font-bold', style: () => ({ color: 'var(--color-danger)' }), render: c => fmtInr(c.nightMarginPerOrder, 2) },
              { key: 'onTimePct', label: 'On-Time %', align: 'right', render: c => fmtPct(c.onTimePct) },
              { key: 'refundRatePct', label: 'Refund %', align: 'right', render: c => fmtPct(c.refundRatePct) },
            ]}
          />
        </ChartCard>
      )}

      {tab === 'unit-economics' && (
        <ChartCard title="Unit Economics Report (cost_sheet.json)" subtitle={ue.formula}>
          <DataTable
            rowKey="segment"
            rows={ue?.segments || []}
            columns={[
              { key: 'segment', label: 'Segment', cellClass: 'font-semibold' },
              { key: 'orders', label: 'Orders', align: 'right', render: s => fmtNumber(s.orders) },
              { key: 'gmv', label: 'GMV', align: 'right', render: s => fmtInr(s.gmv) },
              { key: 'discounts', label: 'Discounts', align: 'right', render: s => fmtInr(s.discounts) },
              { key: 'netRevenue', label: 'Net Revenue', align: 'right', render: s => fmtInr(s.netRevenue) },
              { key: 'riderCost', label: 'Rider Cost', align: 'right', render: s => fmtInr(s.riderCost) },
              { key: 'packagingCost', label: 'Pkg Cost', align: 'right', render: s => fmtInr(s.packagingCost) },
              { key: 'storeNightCost', label: 'Fixed Cost', align: 'right', render: s => fmtInr(s.storeNightCost) },
              { key: 'contributionMargin', label: 'Total CM', align: 'right', cellClass: 'font-semibold', render: s => fmtInr(s.contributionMargin) },
              { key: 'marginPerOrder', label: 'CM / Order', align: 'right', cellClass: 'font-bold', render: s => fmtInr(s.marginPerOrder, 2) },
            ]}
          />
        </ChartCard>
      )}

      {tab === 'experiment' && (
        <div className="z-page-stack">
          <ChartCard title="Experiment Results Report (ITT)" subtitle={exp.methodology}>
            <DataTable
              rowKey="metric"
              rows={exp.metrics || []}
              columns={[
                { key: 'metric', label: 'Metric', cellClass: 'font-medium' },
                { key: 'treatmentMean', label: 'Free Delivery', align: 'right', cellClass: 'font-semibold' },
                { key: 'controlMean', label: 'Control', align: 'right' },
                { key: 'diff', label: 'Diff', align: 'right' },
                { key: 'relativeLiftPct', label: '% Lift', align: 'right', cellClass: 'font-semibold', render: m => `${m.relativeLiftPct}%` },
                { key: 'pValueDisplay', label: 'p-value', align: 'right', sortValue: m => m.pValue },
              ]}
            />
          </ChartCard>
          <ChartCard title="City-Level Treatment Effects" subtitle="ITT lift and margin delta per user by city">
            <DataTable
              rowKey="city"
              rows={expCities}
              columns={[
                { key: 'city', label: 'City', cellClass: 'font-semibold' },
                { key: 'treatmentOrdersPerUser', label: 'Free Del. Ord/User', align: 'right' },
                { key: 'controlOrdersPerUser', label: 'Control Ord/User', align: 'right' },
                { key: 'relativeLiftPct', label: 'Lift %', align: 'right', cellClass: 'font-semibold', render: ce => `+${ce.relativeLiftPct}%` },
                { key: 'pValueDisplay', label: 'p-value', align: 'right' },
                { key: 'marginDiffPerUser', label: 'Var. Margin Diff/User', align: 'right', style: () => ({ color: 'var(--color-danger)' }), render: ce => fmtInr(ce.marginDiffPerUser, 2) },
              ]}
            />
          </ChartCard>
        </div>
      )}

      {tab === 'data-quality' && (
        <ChartCard title="Data Quality Reconciliation Report" subtitle={`Import Run: ${dq.runId} · Raw: ${fmtNumber(dq.rawRowCount)} → Cleaned Delivered: ${fmtNumber(dq.cleanedDeliveredCount)}`}>
          <DataTable
            rowKey="id"
            rows={dqLogs}
            columns={[
              { key: 'stage', label: 'Stage', cellClass: 'font-semibold' },
              { key: 'issueType', label: 'Issue Type', cellClass: 'z-mono' },
              { key: 'recordsAffected', label: 'Records', align: 'right', cellClass: 'font-semibold', render: l => fmtNumber(l.recordsAffected) },
              { key: 'description', label: 'Description' },
            ]}
          />
        </ChartCard>
      )}

      {tab === 'questions' && (
        <ChartCard title="Official Answer Table – All 12 Business Questions" subtitle="Click any question to inspect the underlying SQL query, API endpoint, date window, and population">
          <div className="divide-y" style={{ borderColor: 'var(--border-subtle)' }}>
            {questions.map(q => (
              <div key={q.code} className="py-3">
                <button
                  onClick={() => setExpanded(expanded === q.code ? null : q.code)}
                  className="w-full flex items-start justify-between gap-4 text-left rounded-lg p-2 bg-transparent border-0 cursor-pointer"
                  style={{ color: 'var(--text-primary)' }}
                >
                  <div className="flex items-start gap-3">
                    <span className="z-badge z-badge-info mt-0.5">{q.code}</span>
                    <div>
                      <div className="text-sm font-semibold">{q.metricName}</div>
                      <div className="text-sm font-bold mt-0.5 tabular-nums" style={{ color: 'var(--accent-primary)' }}>{q.resultDisplay}</div>
                    </div>
                  </div>
                  {expanded === q.code ? <ChevronUp className="h-4 w-4 shrink-0 mt-1" /> : <ChevronDown className="h-4 w-4 shrink-0 mt-1" />}
                </button>
                {expanded === q.code && (
                  <div className="mt-2 ml-10 rounded-lg p-3 text-xs space-y-2" style={{ backgroundColor: 'var(--bg-primary)', border: '1px solid var(--border-color)' }}>
                    <p className="m-0">{q.explanation}</p>
                    <div className="flex flex-wrap gap-x-5 gap-y-1 text-[11px]" style={{ color: 'var(--text-secondary)' }}>
                      <span><strong>Date range:</strong> {q.dateRange}</span>
                      <span><strong>Population:</strong> {q.population}</span>
                      <span><strong>API:</strong> <code style={{ color: 'var(--accent-primary)' }}>{q.apiEndpoint}</code></span>
                    </div>
                    <pre className="rounded-md bg-[#10151E] text-slate-100 p-2.5 text-[11px] overflow-x-auto">{q.sqlQuery}</pre>
                  </div>
                )}
              </div>
            ))}
          </div>
        </ChartCard>
      )}

      {tab === 'forecast' && (
        <div className="z-page-stack">
          <ChartCard
            title="4-Week Night Order Demand Forecast (Weeks 17–20)"
            subtitle={`${forecast?.label} · Daily slope: ${forecast?.dailyTrendSlope} orders/day · R² = ${forecast?.rSquared}`}
            action={<span className="z-badge z-badge-warning">FORECAST (Not Actuals)</span>}
          >
            <div className="z-chart-box-lg">
              <ResponsiveContainer width="100%" height="100%">
                <ComposedChart data={forecast?.dailySeries || []}>
                  <CartesianGrid strokeDasharray="3 3" />
                  <XAxis dataKey="date" tickFormatter={d => d.slice(5)} minTickGap={16} />
                  <YAxis />
                  <Tooltip />
                  <Legend />
                  <Area type="monotone" dataKey="upper95" name="95% Upper Bound" stroke="none" fill="var(--chart-primary)" fillOpacity={0.14} />
                  <Line type="monotone" dataKey="actualOrders" name="Actual Orders" stroke="var(--chart-secondary)" strokeWidth={2} dot={false} />
                  <Line type="monotone" dataKey="forecastOrders" name="Forecast Orders" stroke="var(--chart-primary)" strokeWidth={2.5} strokeDasharray="5 4" dot={false} />
                </ComposedChart>
              </ResponsiveContainer>
            </div>
          </ChartCard>

          <ChartCard title="Projected Weekly Totals (Weeks 17–20)" subtitle={`Projected 4-week total: ${fmtNumber(forecast?.totalForecastOrdersNext4Weeks)} night orders · Projected GMV: ${fmtInrCompact(forecast?.totalProjectedGmvNext4Weeks)}`}>
            <DataTable
              rowKey="week"
              rows={forecast?.weeklySummary || []}
              columns={[
                { key: 'label', label: 'Week', cellClass: 'font-semibold' },
                { key: 'forecastOrders', label: 'Forecast Orders', align: 'right', cellClass: 'font-bold', style: () => ({ color: 'var(--accent-primary)' }), render: w => fmtNumber(w.forecastOrders) },
                { key: 'lower95', label: '95% CI Low', align: 'right', render: w => fmtNumber(w.lower95) },
                { key: 'upper95', label: '95% CI High', align: 'right', render: w => fmtNumber(w.upper95) },
                { key: 'projectedGmv', label: 'Projected GMV', align: 'right', render: w => fmtInr(w.projectedGmv) },
              ]}
            />
          </ChartCard>
        </div>
      )}
    </div>
  )
}

function SummaryBox({ label, value }) {
  return (
    <div className="rounded-lg p-3" style={{ backgroundColor: 'var(--bg-primary)', border: '1px solid var(--border-color)' }}>
      <div className="z-kpi-label">{label}</div>
      <div className="mt-1 text-base font-bold tabular-nums" style={{ color: 'var(--text-primary)' }}>{value}</div>
    </div>
  )
}
