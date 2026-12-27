import React, { useEffect, useRef, useState } from 'react'
import { motion, AnimatePresence } from 'framer-motion'
import {
  ResponsiveContainer, BarChart, Bar, XAxis, YAxis, CartesianGrid, Tooltip, Cell
} from 'recharts'
import {
  ShieldCheck, RefreshCw, Upload, AlertTriangle, CheckCircle2, Clock,
  FileWarning, Globe, KeyRound, Lock, Unlock, X
} from 'lucide-react'
import { zipptoApi } from '../services/api'
import { useFilters } from '../context/FilterContext'
import { useToast } from '../context/ToastContext'
import { KpiCard, ChartCard, LoadingState, ErrorState, PageHeader } from '../components/UiPrimitives'
import { StaggerGrid, StaggerItem, RevealSection, EASE_ENTERPRISE } from '../components/MotionPrimitives'
import { DataTable } from '../components/DataTable'
import { fmtNumber } from '../utils/format'

const ADMIN_KEY_SESSION_STORAGE = 'zippto-admin-session-key'

function readSessionAdminKey() {
  try {
    return sessionStorage.getItem(ADMIN_KEY_SESSION_STORAGE) || ''
  } catch {
    return ''
  }
}

function writeSessionAdminKey(key) {
  try {
    if (key) sessionStorage.setItem(ADMIN_KEY_SESSION_STORAGE, key)
    else sessionStorage.removeItem(ADMIN_KEY_SESSION_STORAGE)
  } catch {
    // Ignore storage restrictions
  }
}

export default function DataQualityPage() {
  const { refreshSystemMeta } = useFilters()
  const { notify } = useToast()
  const [summary, setSummary] = useState(null)
  const [logs, setLogs] = useState([])
  const [history, setHistory] = useState([])
  const [loading, setLoading] = useState(true)
  const [importing, setImporting] = useState(false)
  const [liveStatus, setLiveStatus] = useState(null)
  const [modalMode, setModalMode] = useState(null) // 'import' | 'upload' | 'unlock' | 'compress' | null
  const [backupConfirmed, setBackupConfirmed] = useState(false)
  const [pendingZipFile, setPendingZipFile] = useState(null)
  const [adminKeyRequired, setAdminKeyRequired] = useState(false)
  const [sessionAdminKey, setSessionAdminKey] = useState(() => readSessionAdminKey())
  const [adminKeyInput, setAdminKeyInput] = useState('')
  const [verifyingKey, setVerifyingKey] = useState(false)
  const [authError, setAuthError] = useState(null)
  const [actionError, setActionError] = useState(null)
  const [error, setError] = useState(null)
  const fileInputRef = useRef(null)

  const load = async () => {
    if (!summary) setLoading(true)
    setError(null)
    try {
      const [s, l, h, authRes] = await Promise.all([
        zipptoApi.getDataQualitySummary(),
        zipptoApi.getCleaningLog(),
        zipptoApi.getImportHistory(),
        zipptoApi.getImportAuthStatus().catch(() => ({ adminKeyRequired: false })),
      ])
      setSummary(s); setLogs(l); setHistory(h)
      setAdminKeyRequired(Boolean(authRes?.adminKeyRequired))
      setLiveStatus({
        inProgress: s.inProgress,
        progressPct: s.progressPct ?? 100,
        currentStage: s.currentStage || s.status,
      })
    } catch (e) { if (!summary) setError(e?.response?.data?.message || e.message) }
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

  const closeModal = () => {
    setModalMode(null)
    setPendingZipFile(null)
    setAdminKeyInput('')
    setAuthError(null)
  }

  const lockAdminSession = () => {
    writeSessionAdminKey('')
    setSessionAdminKey('')
    setAdminKeyInput('')
    notify('Admin key cleared from this browser tab.', 'info')
  }

  const isAuthFailure = (err) => {
    const status = err?.response?.status
    const msg = String(err?.response?.data?.message || err?.message || '')
    return status === 401 || status === 403 || msg.includes('X-Admin-Key')
  }

  const openImportModal = () => {
    setAuthError(null)
    setActionError(null)
    setAdminKeyInput('')
    setModalMode('import')
  }

  const openCompressModal = () => {
    setAuthError(null)
    setActionError(null)
    setAdminKeyInput('')
    setBackupConfirmed(false)
    setModalMode('compress')
  }

  const openUnlockModal = () => {
    setAuthError(null)
    setAdminKeyInput('')
    setModalMode('unlock')
  }

  const handleZipSelected = (e) => {
    const file = e.target.files?.[0]
    e.target.value = ''
    if (!file) return
    if (!file.name.toLowerCase().endsWith('.zip')) {
      const msg = 'Please select a valid .zip dataset archive.'
      setActionError(msg)
      notify(msg, 'error')
      return
    }
    setAuthError(null)
    setActionError(null)
    setAdminKeyInput('')
    setPendingZipFile(file)
    setModalMode('upload')
  }

  const handleVerifyKeyOnly = async () => {
    const candidate = adminKeyInput.trim()
    if (!candidate) {
      setAuthError('Enter your admin key before verifying.')
      return
    }
    setVerifyingKey(true)
    setAuthError(null)
    try {
      await zipptoApi.verifyAdminKey(candidate)
      writeSessionAdminKey(candidate)
      setSessionAdminKey(candidate)
      notify('Admin key verified for this browser session.', 'success')
      closeModal()
    } catch (err) {
      const msg = err?.response?.data?.message || err.message || 'Invalid X-Admin-Key.'
      setAuthError(msg)
      writeSessionAdminKey('')
      setSessionAdminKey('')
    } finally {
      setVerifyingKey(false)
    }
  }

  const executeAuthorizedAction = async () => {
    const activeKey = adminKeyInput.trim() || sessionAdminKey
    if (adminKeyRequired && !activeKey) {
      setAuthError('Valid X-Admin-Key is required in production. Enter your admin key below.')
      return
    }
    if (modalMode === 'compress' && !backupConfirmed) {
      setAuthError('Please confirm that you have backed up existing database data before compressing tables.')
      return
    }

    const mode = modalMode
    const zipFile = pendingZipFile

    setModalMode(null)
    setAuthError(null)
    setActionError(null)
    setImporting(true)
    setLiveStatus({
      inProgress: true,
      progressPct: mode === 'compress' ? 50 : 5,
      currentStage: mode === 'upload'
        ? 'UPLOADING_AND_VALIDATING_ZIP'
        : mode === 'compress'
        ? 'OPTIMIZING_MYSQL_COMPRESSION'
        : 'VALIDATING_FILES',
    })

    try {
      const res = mode === 'upload'
        ? await zipptoApi.uploadDatasetZip(zipFile, activeKey)
        : mode === 'compress'
        ? await zipptoApi.optimizeStorage(activeKey)
        : await zipptoApi.triggerImport(activeKey)

      if (activeKey) {
        writeSessionAdminKey(activeKey)
        setSessionAdminKey(activeKey)
      }
      setPendingZipFile(null)
      setAdminKeyInput('')
      setBackupConfirmed(false)
      if (mode !== 'compress') {
        setLiveStatus(res)
      }
      notify(
        mode === 'upload'
          ? `ZIP uploaded & imported: ${fmtNumber(res.cleanedDeliveredCount)} delivered orders.`
          : mode === 'compress'
          ? res.message || `MySQL tables compressed to ${res.afterPhysicalMb} MB.`
          : `Import completed: ${fmtNumber(res.cleanedDeliveredCount)} delivered orders loaded.`,
        'success'
      )
      await Promise.all([load(), refreshSystemMeta()])
    } catch (err) {
      const serverMsg = err?.response?.data?.message || err.message
      if (isAuthFailure(err)) {
        writeSessionAdminKey('')
        setSessionAdminKey('')
        setAdminKeyRequired(true)
        setAdminKeyInput('')
        setAuthError(
          `${serverMsg} Enter the matching ZIPPTO_ADMIN_API_KEY configured on the backend.`
        )
        setPendingZipFile(zipFile)
        setModalMode(mode)
        notify(`Authentication failed: ${serverMsg}`, 'error')
      } else {
        setPendingZipFile(null)
        setActionError(serverMsg)
        notify(
          `${mode === 'upload' ? 'ZIP import' : mode === 'compress' ? 'Storage optimization' : 'Import'} failed: ${serverMsg}`,
          'error'
        )
      }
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

  const isSessionUnlocked = Boolean(sessionAdminKey)
  const storageDiag = summary?.storageDiagnostics
  const needsK4Compression = Boolean(
    storageDiag?.available && storageDiag?.compressionKeyBlock4Supported && storageDiag?.ordersKeyBlockSize !== 4
  )

  return (
    <div className="z-page-stack">
      <PageHeader
        title="Data Quality & Staged Ingestion Monitor"
        subtitle={`Full reconciliation from raw CSV/JSON to MySQL 8 tables · Latest Run: ${summary?.runId || 'None'}`}
        badge={
          <div className="flex items-center gap-2 flex-wrap">
            <span className={`z-badge ${summary?.status === 'COMPLETED' ? 'z-badge-positive' : 'z-badge-warning'}`}>
              {summary?.status || 'NOT_IMPORTED'}
            </span>
            {storageDiag?.available && (
              <span className={`z-badge ${storageDiag?.ordersKeyBlockSize === 4 ? 'z-badge-positive' : 'z-badge-warning'}`}>
                MySQL: {storageDiag.physicalTablespaceMb || storageDiag.totalAllocatedMb} MB (k={storageDiag.ordersKeyBlockSize || 'dyn'})
              </span>
            )}
            {adminKeyRequired && (
              isSessionUnlocked ? (
                <button
                  type="button"
                  onClick={lockAdminSession}
                  className="z-badge z-badge-positive cursor-pointer bg-transparent"
                  title="Click to clear admin key from this browser tab"
                >
                  <Unlock className="h-3 w-3" /> Admin Unlocked · Lock
                </button>
              ) : (
                <button
                  type="button"
                  onClick={openUnlockModal}
                  className="z-badge z-badge-warning cursor-pointer bg-transparent"
                  title="Enter ZIPPTO_ADMIN_API_KEY to authorize uploads and re-imports"
                >
                  <Lock className="h-3 w-3" /> Admin Key Required
                </button>
              )
            )}
          </div>
        }
        action={
          <div className="flex items-center gap-2 flex-wrap">
            <input ref={fileInputRef} type="file" accept=".zip" onChange={handleZipSelected} className="hidden" />
            {needsK4Compression && (
              <motion.button whileTap={{ scale: 0.97 }} onClick={openCompressModal} disabled={importing} className="z-btn z-btn-secondary">
                <ShieldCheck className="h-3.5 w-3.5" />
                Compress DB (k=4)
              </motion.button>
            )}
            <motion.button whileTap={{ scale: 0.97 }} onClick={() => fileInputRef.current?.click()} disabled={importing} className="z-btn z-btn-secondary">
              <Upload className="h-3.5 w-3.5" />
              Upload Dataset ZIP
            </motion.button>
            <motion.button whileTap={{ scale: 0.97 }} onClick={openImportModal} disabled={importing} className="z-btn z-btn-primary">
              <RefreshCw className={`h-3.5 w-3.5 ${importing ? 'animate-spin' : ''}`} />
              {importing ? 'Importing...' : 'Run Staged Import'}
            </motion.button>
          </div>
        }
      />

      {actionError && (
        <div className="z-error-banner flex items-start justify-between gap-3">
          <div>
            <h4 className="text-sm font-semibold m-0">Dataset Ingestion Error</h4>
            <p className="mt-1 text-xs opacity-90 mb-0">{actionError}</p>
          </div>
          <button
            type="button"
            onClick={() => setActionError(null)}
            aria-label="Dismiss error"
            className="bg-transparent border-0 cursor-pointer"
            style={{ color: 'var(--color-danger)' }}
          >
            <X className="h-4 w-4" />
          </button>
        </div>
      )}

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
        {modalMode && (
          <motion.div
            initial={{ opacity: 0 }}
            animate={{ opacity: 1 }}
            exit={{ opacity: 0 }}
            className="z-modal-backdrop"
            onClick={closeModal}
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
                <div
                  className="z-kpi-icon"
                  style={{
                    backgroundColor: modalMode === 'unlock' ? 'var(--accent-primary-soft)' : 'var(--color-warning-soft)',
                    color: modalMode === 'unlock' ? 'var(--accent-primary)' : 'var(--color-warning)',
                  }}
                >
                  {modalMode === 'unlock' ? <KeyRound className="h-4 w-4" /> : <AlertTriangle className="h-4 w-4" />}
                </div>
                <div className="min-w-0 flex-1">
                  <h3 className="z-card-title">
                    {modalMode === 'upload'
                      ? 'Confirm & Authorize Dataset ZIP Upload'
                      : modalMode === 'unlock'
                      ? 'Authorize Admin Ingestion Key'
                      : modalMode === 'compress'
                      ? 'Compress InnoDB Tables (KEY_BLOCK_SIZE=4)'
                      : 'Confirm Staged Dataset Re-Import'}
                  </h3>
                  <p className="z-card-subtitle mt-1 leading-relaxed">
                    {modalMode === 'upload' && pendingZipFile
                      ? `Selected archive: ${pendingZipFile.name} (${(pendingZipFile.size / (1024 * 1024)).toFixed(2)} MB). Files are validated in staging before atomically updating MySQL.`
                      : modalMode === 'unlock'
                      ? 'Enter the backend ZIPPTO_ADMIN_API_KEY once to authorize dataset uploads and staged re-imports for this tab session. Never stored in Vite bundles or public storage.'
                      : modalMode === 'compress'
                      ? 'Non-destructively alters refunds, experiment_assignments, customers, and orders to ROW_FORMAT=COMPRESSED KEY_BLOCK_SIZE=4 (preserving all rows, indexes, and foreign keys) and recalculates peak storage.'
                      : 'Validates all 7 dataset files from the configured backend directory, re-runs UTC→IST normalization and deduplication, and atomically replaces MySQL analytics records.'}
                  </p>
                  {modalMode === 'compress' && (
                    <label className="mt-3 flex items-start gap-2 text-xs cursor-pointer select-none">
                      <input
                        type="checkbox"
                        checked={backupConfirmed}
                        onChange={e => setBackupConfirmed(e.target.checked)}
                        className="mt-0.5"
                      />
                      <span>I confirm existing production MySQL data has been backed up before converting non-empty tables.</span>
                    </label>
                  )}
                </div>
              </div>

              {(adminKeyRequired || modalMode === 'unlock') && (
                <div className="space-y-2">
                  <div className="flex items-center justify-between gap-2">
                    <label htmlFor="zippto-admin-key-input" className="z-kpi-label">
                      Admin Key (<span className="z-mono">X-Admin-Key</span>)
                    </label>
                    {isSessionUnlocked && modalMode !== 'unlock' && (
                      <span className="z-badge z-badge-positive">
                        <Unlock className="h-3 w-3" /> Using active tab session key
                      </span>
                    )}
                  </div>
                  <input
                    id="zippto-admin-key-input"
                    type="password"
                    autoComplete="off"
                    value={adminKeyInput}
                    onChange={e => {
                      setAdminKeyInput(e.target.value)
                      if (authError) setAuthError(null)
                    }}
                    onKeyDown={e => {
                      if (e.key === 'Enter') {
                        e.preventDefault()
                        modalMode === 'unlock' ? handleVerifyKeyOnly() : executeAuthorizedAction()
                      }
                    }}
                    placeholder={
                      isSessionUnlocked && modalMode !== 'unlock'
                        ? 'Leave blank to reuse session key, or paste a new key'
                        : 'Paste server ZIPPTO_ADMIN_API_KEY...'
                    }
                    className="z-input w-full"
                  />
                  {authError && (
                    <div
                      className="rounded-md px-3 py-2 text-xs"
                      style={{
                        backgroundColor: 'var(--color-danger-soft)',
                        color: 'var(--color-danger)',
                        border: '1px solid rgba(220, 104, 104, 0.35)',
                      }}
                    >
                      {authError}
                    </div>
                  )}
                </div>
              )}

              <div className="flex justify-end gap-2">
                <button type="button" onClick={closeModal} className="z-btn z-btn-secondary">Cancel</button>
                {modalMode === 'unlock' ? (
                  <button type="button" onClick={handleVerifyKeyOnly} disabled={verifyingKey} className="z-btn z-btn-primary">
                    <KeyRound className="h-3.5 w-3.5" />
                    {verifyingKey ? 'Verifying...' : 'Verify & Unlock Session'}
                  </button>
                ) : (
                  <button type="button" onClick={executeAuthorizedAction} className="z-btn z-btn-primary">
                    {modalMode === 'upload'
                      ? 'Authorize & Upload ZIP'
                      : modalMode === 'compress'
                      ? 'Confirm & Compress Tables'
                      : 'Confirm & Start Import'}
                  </button>
                )}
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
