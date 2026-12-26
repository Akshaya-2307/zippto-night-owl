import React, { useEffect, useRef, useState } from 'react'
import { motion, AnimatePresence } from 'framer-motion'
import {
  ResponsiveContainer, BarChart, Bar, XAxis, YAxis, CartesianGrid, Tooltip, Cell
} from 'recharts'
import { ShieldCheck, RefreshCw, Upload, AlertTriangle, CheckCircle2, Clock, FileWarning, Globe } from 'lucide-react'
import { zipptoApi } from '../services/api'
import { useFilters } from '../context/FilterContext'
import { useToast } from '../context/ToastContext'
import { KpiCard, ChartCard, LoadingState, ErrorState, PageHeader } from '../components/UiPrimitives'
import { StaggerGrid, StaggerItem, RevealSection, EASE_ENTERPRISE } from '../components/MotionPrimitives'
import { DataTable } from '../components/DataTable'
import { fmtNumber } from '../utils/format'

export default function DataQualityPage() {
  const { refreshSystemMeta } = useFilters()
  const { notify } = useToast()
  const [summary, setSummary] = useState(null)
  const [logs, setLogs] = useState([])
  const [history, setHistory] = useState([])
  const [loading, setLoading] = useState(true)
  const [importing, setImporting] = useState(false)
  const [liveStatus, setLiveStatus] = useState(null)
  const [confirmOpen, setConfirmOpen] = useState(false)
  const [error, setError] = useState(null)
  const fileInputRef = useRef(null)

  const load = async () => {
    setLoading(true); setError(null)
    try {
      const [s, l, h] = await Promise.all([
        zipptoApi.getDataQualitySummary(),
        zipptoApi.getCleaningLog(),
        zipptoApi.getImportHistory(),
      ])
      setSummary(s); setLogs(l); setHistory(h)
      setLiveStatus({
        inProgress: s.inProgress,
        progressPct: s.progressPct ?? 100,
        currentStage: s.currentStage || s.status,
      })
    } catch (e) { setError(e?.response?.data?.message || e.message) }
    finally { setLoading(false) }
  }

  useEffect(() => { load() }, [])

  useEffect(() => {
    if (!importing) return
    const timer = setInterval(() => {
      zipptoApi.getImportStatus().then(st => setLiveStatus(st)).catch(() => {})
    }, 1000)
    return () => clearInterval(timer)
  }, [importing])

  const executeReimport = async () => {
    setConfirmOpen(false)
    setImporting(true)
    setLiveStatus({ inProgress: true, progressPct: 5, currentStage: 'VALIDATING_FILES' })
    try {
      const res = await zipptoApi.triggerImport()
      setLiveStatus(res)
      notify(`Import completed: ${fmtNumber(res.cleanedDeliveredCount)} delivered orders loaded.`, 'success')
      await Promise.all([load(), refreshSystemMeta()])
    } catch (e) {
      const msg = e?.response?.data?.message || e.message
      notify(`Import failed: ${msg}`, 'error')
      setError(msg)
    } finally {
      setImporting(false)
    }
  }

  const handleZipUpload = async (e) => {
    const file = e.target.files?.[0]
    e.target.value = ''
    if (!file) return
    setImporting(true)
    setLiveStatus({ inProgress: true, progressPct: 5, currentStage: 'UPLOADING_AND_VALIDATING_ZIP' })
    try {
      const res = await zipptoApi.uploadDatasetZip(file)
      setLiveStatus(res)
      notify(`ZIP uploaded & imported: ${fmtNumber(res.cleanedDeliveredCount)} delivered orders.`, 'success')
      await Promise.all([load(), refreshSystemMeta()])
    } catch (err) {
      const msg = err?.response?.data?.message || err.message
      notify(`ZIP import rejected: ${msg}`, 'error')
    } finally {
      setImporting(false)
    }
  }

  if (loading) return <LoadingState />
  if (error && !summary) return <ErrorState message={error} onRetry={load} />

  const waterfall = [
    { name: 'Raw Rows', count: summary?.rawRowCount || 0, color: 'var(--chart-axis)' },
    { name: 'Dup Removed', count: summary?.duplicateRowsRemoved || 0, color: 'var(--color-danger)' },
    { name: 'Test Removed', count: summary?.testRowsRemoved || 0, color: 'var(--color-warning)' },
    { name: 'Refund Rows', count: summary?.refundRowsLoaded || 0, color: 'var(--chart-secondary)' },
    { name: 'Cancelled', count: summary?.cancelledOrdersCount || 0, color: 'var(--chart-muted)' },
    { name: 'Clean Delivered', count: summary?.cleanedDeliveredCount || 0, color: 'var(--color-success)' },
  ]

  return (
    <div className="z-page-stack">
      <PageHeader
        title="Data Quality & Staged Ingestion Monitor"
        subtitle={`Full reconciliation from raw CSV/JSON to MySQL 8 tables · Latest Run: ${summary?.runId || 'None'}`}
        badge={
          <span className={`z-badge ${summary?.status === 'COMPLETED' ? 'z-badge-positive' : 'z-badge-warning'}`}>
            {summary?.status || 'NOT_IMPORTED'}
          </span>
        }
        action={
          <div className="flex items-center gap-2 flex-wrap">
            <input ref={fileInputRef} type="file" accept=".zip" onChange={handleZipUpload} className="hidden" />
            <motion.button whileTap={{ scale: 0.97 }} onClick={() => fileInputRef.current?.click()} disabled={importing} className="z-btn z-btn-secondary">
              <Upload className="h-3.5 w-3.5" />
              Upload Dataset ZIP
            </motion.button>
            <motion.button whileTap={{ scale: 0.97 }} onClick={() => setConfirmOpen(true)} disabled={importing} className="z-btn z-btn-primary">
              <RefreshCw className={`h-3.5 w-3.5 ${importing ? 'animate-spin' : ''}`} />
              {importing ? 'Importing...' : 'Run Staged Import'}
            </motion.button>
          </div>
        }
      />

      <AnimatePresence>
        {(importing || liveStatus?.inProgress) && (
          <motion.div
            initial={{ opacity: 0, y: -6 }}
            animate={{ opacity: 1, y: 0 }}
            exit={{ opacity: 0, y: -6 }}
            className="z-card"
            style={{ borderColor: 'var(--accent-primary)', backgroundColor: 'var(--accent-primary-soft)' }}
          >
            <div className="flex items-center justify-between text-xs font-semibold mb-2">
              <span>Stage: {liveStatus?.currentStage || 'RUNNING'}</span>
              <span className="tabular-nums">{liveStatus?.progressPct || 0}%</span>
            </div>
            <div className="h-2 w-full rounded-full overflow-hidden" style={{ backgroundColor: 'var(--bg-secondary)' }}>
              <div className="h-full transition-all duration-300" style={{ width: `${liveStatus?.progressPct || 10}%`, backgroundColor: 'var(--accent-primary)' }} />
            </div>
            <p className="text-[11px] mt-2 mb-0" style={{ color: 'var(--text-secondary)' }}>
              Files, headers, data types, and foreign keys are validated in staging before any MySQL tables are replaced.
            </p>
          </motion.div>
        )}
      </AnimatePresence>

      <AnimatePresence>
        {confirmOpen && (
          <motion.div
            initial={{ opacity: 0 }}
            animate={{ opacity: 1 }}
            exit={{ opacity: 0 }}
            className="z-modal-backdrop"
            onClick={() => setConfirmOpen(false)}
          >
            <motion.div
              initial={{ opacity: 0, scale: 0.96, y: -8 }}
              animate={{ opacity: 1, scale: 1, y: 0 }}
              exit={{ opacity: 0, scale: 0.96, y: -8 }}
              transition={{ duration: 0.18, ease: EASE_ENTERPRISE }}
              className="z-modal space-y-4"
              onClick={e => e.stopPropagation()}
            >
              <div className="flex items-start gap-3">
                <div className="z-kpi-icon" style={{ backgroundColor: 'var(--color-warning-soft)', color: 'var(--color-warning)' }}>
                  <AlertTriangle className="h-4 w-4" />
                </div>
                <div>
                  <h3 className="z-card-title">Confirm Staged Dataset Re-Import</h3>
                  <p className="z-card-subtitle mt-1 leading-relaxed">
                    This validates all 7 dataset files, re-runs UTC→IST normalization, deduplication, and refund extraction, and atomically replaces existing MySQL analytics records. Failed validations preserve existing data.
                  </p>
                </div>
              </div>
              <div className="flex justify-end gap-2">
                <button onClick={() => setConfirmOpen(false)} className="z-btn z-btn-secondary">Cancel</button>
                <button onClick={executeReimport} className="z-btn z-btn-primary">Confirm &amp; Start Import</button>
              </div>
            </motion.div>
          </motion.div>
        )}
      </AnimatePresence>

      <StaggerGrid>
        <StaggerItem>
          <KpiCard title="Raw Row Count" value={fmtNumber(summary?.rawRowCount)} rawValue={summary?.rawRowCount} formatter={v => fmtNumber(Math.round(v))} subtitle="Total rows in orders.csv" tooltip="Raw row count prior to deduplication, test filtering, and refund extraction." />
        </StaggerItem>
        <StaggerItem>
          <KpiCard title="Cleaned Delivered (Q1)" value={fmtNumber(summary?.cleanedDeliveredCount)} rawValue={summary?.cleanedDeliveredCount} formatter={v => fmtNumber(Math.round(v))} badge="Verified" badgeTone="positive" subtitle={`${fmtNumber(summary?.dbPostLaunchNightDelivered)} post-launch night`} tooltip="Final cleaned DELIVERED orders across all 16 weeks." icon={ShieldCheck} />
        </StaggerItem>
        <StaggerItem>
          <KpiCard title="Duplicates Removed (Q10)" value={fmtNumber(summary?.duplicateRowsRemoved)} rawValue={summary?.duplicateRowsRemoved} formatter={v => fmtNumber(Math.round(v))} badgeTone="negative" badge="After Norm." subtitle="Exact + city/UTC variants" tooltip="Duplicate order_id rows removed after city & UTC→IST normalization." icon={FileWarning} />
        </StaggerItem>
        <StaggerItem>
          <KpiCard title="UTC Rows Detected (Q11)" value={fmtNumber(summary?.utcRawRowCount)} rawValue={summary?.utcRawRowCount} formatter={v => fmtNumber(Math.round(v))} badgeTone="warning" badge="legacy_pos" subtitle="Converted UTC → IST (+05:30)" tooltip="Raw rows stamped in UTC (legacy_pos) converted to Asia/Kolkata (+05:30)." icon={Globe} />
        </StaggerItem>
      </StaggerGrid>

      <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-5 gap-4">
        <KpiCard title="Test Rows Removed" value={fmtNumber(summary?.testRowsRemoved)} subtitle="is_test = True (C_TEST_QA)" />
        <KpiCard title="City Corrections" value={fmtNumber(summary?.cityCorrectionsCount)} subtitle="Normalized to 4 cities" />
        <KpiCard title="Refund Rows Linked" value={fmtNumber(summary?.refundRowsLoaded)} subtitle="Negative -R rows → refunds" />
        <KpiCard title="Invalid Records" value={fmtNumber(summary?.invalidRecordsCount)} badgeTone={Number(summary?.invalidRecordsCount) === 0 ? 'positive' : 'warning'} badge={Number(summary?.invalidRecordsCount) === 0 ? 'Clean' : 'Skipped'} subtitle="Malformed or orphan rows" />
        <KpiCard title="Store-Night Grid" value={fmtNumber(summary?.dbStoreNightCostRows)} subtitle={`Zero-order nights: ${fmtNumber(summary?.dbZeroOrderStoreNights)}`} />
      </div>

      <RevealSection>
        <div className="z-grid-12">
          <div className="z-col-6">
            <ChartCard title="Before / After Cleaning Waterfall" subtitle="Row volumes across ingestion & cleaning stages">
              <div className="z-chart-box-sm">
                <ResponsiveContainer width="100%" height="100%">
                  <BarChart data={waterfall}>
                    <CartesianGrid strokeDasharray="3 3" />
                    <XAxis dataKey="name" />
                    <YAxis />
                    <Tooltip formatter={v => fmtNumber(v)} />
                    <Bar dataKey="count" radius={[4, 4, 0, 0]} animationDuration={600}>
                      {waterfall.map(w => <Cell key={w.name} fill={w.color} />)}
                    </Bar>
                  </BarChart>
                </ResponsiveContainer>
              </div>
            </ChartCard>
          </div>

          <div className="z-col-6">
            <ChartCard title="City Spelling Corrections Applied" subtitle="Raw city variants mapped to canonical names inside MySQL">
              <DataTable
                rowKey="rawCity"
                rows={summary?.cityVariantBreakdown || []}
                scrollable
                maxHeight="240px"
                columns={[
                  { key: 'rawCity', label: 'Raw City Value', cellClass: 'z-mono', style: () => ({ color: 'var(--color-danger)' }), render: v => `"${v.rawCity}"` },
                  { key: 'canonicalCity', label: 'Canonical City', cellClass: 'font-semibold', style: () => ({ color: 'var(--color-success)' }) },
                  { key: 'orderCount', label: 'Cleaned Orders', align: 'right', render: v => fmtNumber(v.orderCount) },
                ]}
              />
            </ChartCard>
          </div>
        </div>
      </RevealSection>

      <RevealSection delay={0.05}>
        <ChartCard title="Import Execution History" subtitle="Persisted run history in MySQL table import_runs">
          <DataTable
            rowKey="runId"
            rows={history}
            columns={[
              { key: 'runId', label: 'Run ID', cellClass: 'z-mono font-semibold' },
              {
                key: 'status',
                label: 'Status',
                render: h => (
                  <span className={`z-badge ${h.status === 'COMPLETED' ? 'z-badge-positive' : h.status === 'FAILED' ? 'z-badge-negative' : 'z-badge-info'}`}>
                    {h.status === 'COMPLETED' ? <CheckCircle2 className="h-3 w-3" /> : <Clock className="h-3 w-3" />}
                    {h.status}
                  </span>
                ),
              },
              { key: 'startedAt', label: 'Started', render: h => String(h.startedAt || '').replace('T', ' ').slice(0, 19) },
              { key: 'rawRowCount', label: 'Raw Rows', align: 'right', render: h => fmtNumber(h.rawRowCount) },
              { key: 'cleanedDeliveredCount', label: 'Delivered', align: 'right', cellClass: 'font-semibold', render: h => fmtNumber(h.cleanedDeliveredCount) },
              { key: 'duplicateRowsRemoved', label: 'Dups', align: 'right', render: h => fmtNumber(h.duplicateRowsRemoved) },
              { key: 'invalidRecordsCount', label: 'Invalid', align: 'right', render: h => fmtNumber(h.invalidRecordsCount) },
              { key: 'message', label: 'Summary', cellClass: 'max-w-md truncate' },
            ]}
          />
        </ChartCard>
      </RevealSection>

      <RevealSection delay={0.08}>
        <ChartCard title="Data Quality Cleaning Logs" subtitle="Persisted in MySQL table data_quality_logs">
          <DataTable
            rowKey="id"
            rows={logs}
            columns={[
              { key: 'stage', label: 'Stage', cellClass: 'font-semibold', style: () => ({ color: 'var(--accent-primary)' }) },
              { key: 'issueType', label: 'Issue Type', cellClass: 'z-mono' },
              { key: 'recordsAffected', label: 'Records Affected', align: 'right', cellClass: 'font-semibold', render: l => fmtNumber(l.recordsAffected) },
              {
                key: 'description',
                label: 'Description & Details',
                render: l => (
                  <div>
                    <div>{l.description}</div>
                    {l.sampleDetails && (
                      <pre className="mt-1.5 rounded-md p-2 text-[10px] overflow-x-auto" style={{ backgroundColor: 'var(--bg-primary)', color: 'var(--text-primary)' }}>
                        {JSON.stringify(l.sampleDetails, null, 2)}
                      </pre>
                    )}
                  </div>
                ),
              },
            ]}
          />
        </ChartCard>
      </RevealSection>
    </div>
  )
}
