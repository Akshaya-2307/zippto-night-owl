import React, { useEffect, useState } from 'react'
import {
  ResponsiveContainer, BarChart, Bar, XAxis, YAxis, CartesianGrid, Tooltip, ReferenceLine, Cell
} from 'recharts'
import { SlidersHorizontal, Moon, Sun, Building2, IndianRupee } from 'lucide-react'
import { zipptoApi, isAbortError } from '../services/api'
import { useFilters } from '../context/FilterContext'
import { KpiCard, ChartCard, LoadingState, ErrorState, EmptyState, PageHeader, SectionSkeleton } from '../components/UiPrimitives'
import { StaggerGrid, StaggerItem, RevealSection } from '../components/MotionPrimitives'
import { DataTable } from '../components/DataTable'
import { fmtNumber, fmtInr, fmtInrCompact } from '../utils/format'

export default function UnitEconomicsPage() {
  const { filters, resetFilters } = useFilters()
  const [cm, setCm] = useState(null)
  const [byHour, setByHour] = useState(null)
  const [byCity, setByCity] = useState(null)
  const [byStore, setByStore] = useState(null)
  const [loading, setLoading] = useState(true)
  const [refreshing, setRefreshing] = useState(false)
  const [error, setError] = useState(null)

  const [sim, setSim] = useState({
    riderCostChangePct: 0,
    deliveryFeeInr: 25,
    discountPctChange: 0,
    nightVolumeChangePct: 0,
    storeCostChangePct: 0,
    city: 'ALL',
  })
  const [debouncedSim, setDebouncedSim] = useState(sim)
  const [simResult, setSimResult] = useState(null)
  const [simError, setSimError] = useState(null)
  const [lastUpdated, setLastUpdated] = useState(null)

  useEffect(() => {
    const t = setTimeout(() => setDebouncedSim(sim), 150)
    return () => clearTimeout(t)
  }, [JSON.stringify(sim)])

  const load = (signal) => {
    if (!cm) setLoading(true)
    setRefreshing(true)
    setError(null)
    // Priority 1: Core Contribution Margin KPIs + Waterfall + P&L unlock immediately
    const pCm = zipptoApi.getContributionMargin(filters, signal)
      .then(a => {
        if (signal?.aborted) return
        setCm(a)
        setLoading(false)
        setLastUpdated(new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', second: '2-digit' }))
      })
      .catch(e => {
        if (!isAbortError(e)) { setError(e?.response?.data?.message || e.message); setLoading(false) }
      })

    // Priority 2 & 3: Hourly, City, and Store breakdowns load independently in place
    const pHour = zipptoApi.getMarginByHour(filters, signal).then(b => { if (!signal?.aborted) setByHour(b) }).catch(() => {})
    const pCity = zipptoApi.getMarginByCity(filters, signal).then(c => { if (!signal?.aborted) setByCity(c) }).catch(() => {})
    const pStore = zipptoApi.getMarginByStore(filters, signal).then(s => { if (!signal?.aborted) setByStore(s) }).catch(() => {})

    Promise.allSettled([pCm, pHour, pCity, pStore]).then(() => {
      if (!signal?.aborted) setRefreshing(false)
    })
  }

  useEffect(() => {
    const controller = new AbortController()
    load(controller.signal)
    return () => controller.abort()
  }, [JSON.stringify(filters)])

  useEffect(() => {
    const controller = new AbortController()
    setSimError(null)
    zipptoApi.runWhatIf(debouncedSim, controller.signal)
      .then(res => { if (!controller.signal.aborted) setSimResult(res) })
      .catch(e => { if (!isAbortError(e)) setSimError(e?.response?.data?.message || e.message) })
    return () => controller.abort()
  }, [JSON.stringify(debouncedSim)])

  if (loading && !cm) return <LoadingState label="Loading Unit Economics P&L..." />
  if (error && !cm) return <ErrorState message={error} onRetry={() => load()} />
  if (!cm || cm.totalOrders === 0) {
    return <EmptyState title="No unit economics data matches the current filters" onAction={resetFilters} />
  }

  const cityRows = byCity || []
  const storeRows = byStore || []
  const hourData = byHour || { byHour: [], byHourBand: [] }

  const nightSeg = cm?.segments?.find(s => s.segment === 'NIGHT') || {}
  const daySeg = cm?.segments?.find(s => s.segment === 'DAY') || {}

  // Build real Financial Waterfall for Night Operations (or active segment if DAY-only)
  const wfSrc = Number(nightSeg.orders || 0) > 0 ? nightSeg : daySeg
  const wfNetRev = Number(wfSrc.netRevenue || 0)
  const wfRider = Number(wfSrc.riderCost || 0)
  const wfPkg = Number(wfSrc.packagingCost || 0)
  const wfFixed = Number(wfSrc.storeNightCost || 0)
  const wfCm = Number(wfSrc.contributionMargin || 0)
  const waterfallData = [
    { step: 'Net Revenue', base: 0, value: wfNetRev, display: wfNetRev, color: 'var(--chart-secondary)' },
    { step: 'Rider Cost', base: wfNetRev - wfRider, value: wfRider, display: -wfRider, color: 'var(--color-warning)' },
    { step: 'Packaging (₹7)', base: wfNetRev - wfRider - wfPkg, value: wfPkg, display: -wfPkg, color: 'var(--chart-muted)' },
    { step: 'Store Fixed', base: Math.min(wfNetRev - wfRider - wfPkg, wfCm), value: wfFixed, display: -wfFixed, color: 'var(--color-danger)' },
    { step: 'Contrib. Margin', base: Math.min(0, wfCm), value: Math.abs(wfCm), display: wfCm, color: wfCm >= 0 ? 'var(--color-success)' : 'var(--color-danger)' },
  ]

  const pnlRows = [
    { label: 'Delivered Orders', night: fmtNumber(nightSeg.orders), day: fmtNumber(daySeg.orders) },
    { label: 'Gross GMV', night: fmtInr(nightSeg.gmv), day: fmtInr(daySeg.gmv) },
    { label: '(−) Discounts', night: fmtInr(nightSeg.discounts), day: fmtInr(daySeg.discounts) },
    { label: '(+) Delivery Fees Collected', night: fmtInr(nightSeg.deliveryFees), day: fmtInr(daySeg.deliveryFees) },
    { label: '= Net Revenue [22%×(GMV−Disc)+Fee]', night: fmtInr(nightSeg.netRevenue), day: fmtInr(daySeg.netRevenue), highlight: true },
    { label: '(−) Rider Cost', night: fmtInr(nightSeg.riderCost), day: fmtInr(daySeg.riderCost) },
    { label: '(−) Packaging Cost (₹7/order)', night: fmtInr(nightSeg.packagingCost), day: fmtInr(daySeg.packagingCost) },
    { label: '(−) Night Store Fixed Cost', night: fmtInr(nightSeg.storeNightCost), day: fmtInr(daySeg.storeNightCost) },
    { label: '= Contribution Margin', night: fmtInr(nightSeg.contributionMargin), day: fmtInr(daySeg.contributionMargin), highlight: true },
    { label: 'Margin per Order (before fixed)', night: fmtInr(nightSeg.marginBeforeFixedPerOrder, 2), day: fmtInr(daySeg.marginBeforeFixedPerOrder, 2) },
    { label: 'Margin per Order (fully loaded)', night: fmtInr(nightSeg.marginPerOrder, 2), day: fmtInr(daySeg.marginPerOrder, 2), highlight: true },
  ]

  return (
    <div className="z-page-stack">
      <PageHeader
        title="Unit Economics & Financial Waterfall"
        subtitle={`${cm?.formula} — ${cm?.allocationMethod}`}
        badge={refreshing ? <span className="z-badge z-badge-info">Updating…</span> : (lastUpdated ? <span className="z-badge z-badge-neutral">Synced {lastUpdated}</span> : null)}
      />

      <StaggerGrid>
        <StaggerItem>
          <KpiCard
            title="Night CM / Order"
            value={fmtInr(cm?.nightMarginPerOrder, 2)}
            rawValue={cm?.nightMarginPerOrder}
            formatter={v => fmtInr(v, 2)}
            badge={Number(cm?.nightMarginPerOrder) < 0 ? 'Margin-Negative' : 'Margin-Positive'}
            badgeTone={Number(cm?.nightMarginPerOrder) < 0 ? 'negative' : 'positive'}
            subtitle={`Total Night CM: ${fmtInrCompact(cm?.nightContributionMargin)}`}
            tooltip="Fully loaded night contribution margin divided by delivered night orders."
            icon={Moon}
          />
        </StaggerItem>
        <StaggerItem>
          <KpiCard
            title="Day CM / Order"
            value={fmtInr(cm?.dayMarginPerOrder, 2)}
            rawValue={cm?.dayMarginPerOrder}
            formatter={v => fmtInr(v, 2)}
            badge={Number(cm?.dayMarginPerOrder) >= 0 ? 'Margin-Positive' : 'Margin-Negative'}
            badgeTone={Number(cm?.dayMarginPerOrder) >= 0 ? 'positive' : 'negative'}
            subtitle={`Total Day CM: ${fmtInrCompact(cm?.dayContributionMargin)}`}
            tooltip="Daytime contribution margin divided by delivered day orders."
            icon={Sun}
          />
        </StaggerItem>
        <StaggerItem>
          <KpiCard
            title="Store-Night Fixed Cost"
            value={fmtInrCompact(cm?.storeNightCost)}
            rawValue={cm?.storeNightCost}
            formatter={v => fmtInrCompact(v)}
            subtitle="All 16 night stores × ₹2,300/night (incl. 0-order)"
            tooltip="Every night-enabled store incurs ₹2,300 per night since launch regardless of order count."
            icon={Building2}
          />
        </StaggerItem>
        <StaggerItem>
          <KpiCard
            title="Combined Contribution Margin"
            value={fmtInrCompact(cm?.totalContributionMargin)}
            rawValue={cm?.totalContributionMargin}
            formatter={v => fmtInrCompact(v)}
            subtitle={`${fmtInr(cm?.marginPerOrder, 2)} / order · Net Rev: ${fmtInrCompact(cm?.totalNetRevenue)}`}
            tooltip="Combined Night + Day contribution margin after all variable and fixed store-night costs."
            icon={IndianRupee}
          />
        </StaggerItem>
      </StaggerGrid>

      <RevealSection>
        <div className="z-grid-12">
          <div className="z-col-6">
            <ChartCard
              title={`${Number(nightSeg.orders || 0) > 0 ? 'Night' : 'Day'} Financial Waterfall (INR)`}
              subtitle="Bridge from Net Revenue to Contribution Margin after rider, packaging, and store-night fixed costs"
            >
              <div className="z-chart-box-lg">
                <ResponsiveContainer width="100%" height="100%">
                  <BarChart data={waterfallData}>
                    <CartesianGrid strokeDasharray="3 3" />
                    <XAxis dataKey="step" />
                    <YAxis tickFormatter={v => fmtInrCompact(v).replace('₹', '')} />
                    <Tooltip formatter={(_, __, p) => [fmtInr(p?.payload?.display, 0), p?.payload?.step]} />
                    <ReferenceLine y={0} stroke="#64748B" />
                    <Bar dataKey="base" stackId="wf" fill="transparent" isAnimationActive={false} />
                    <Bar dataKey="value" stackId="wf" radius={[4, 4, 0, 0]} animationDuration={650}>
                      {waterfallData.map(w => <Cell key={w.step} fill={w.color} />)}
                    </Bar>
                  </BarChart>
                </ResponsiveContainer>
              </div>
            </ChartCard>
          </div>

          <div className="z-col-6">
            <ChartCard title="Night vs Day P&L Breakdown" subtitle="Exact cost_sheet.json formula">
              <div className="z-table-wrap">
                <table className="z-table">
                  <thead>
                    <tr>
                      <th>P&amp;L Line Item</th>
                      <th className="z-num">Night (00–04 IST)</th>
                      <th className="z-num">Day (All Other)</th>
                    </tr>
                  </thead>
                  <tbody>
                    {pnlRows.map(r => (
                      <tr key={r.label} className={r.highlight ? 'is-highlight' : ''}>
                        <td>{r.label}</td>
                        <td className="z-num">{r.night}</td>
                        <td className="z-num">{r.day}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </ChartCard>
          </div>
        </div>
      </RevealSection>

      <RevealSection delay={0.05}>
        <div className="z-grid-12">
          <div className="z-col-4">
            <ChartCard title="City-Wise Night Margin / Order" subtitle="Includes ₹2,300/store-night fixed allocation">
              <div className="z-chart-box-sm">
                {byCity === null ? (
                  <SectionSkeleton height="100%" />
                ) : (
                <ResponsiveContainer width="100%" height="100%">
                  <BarChart data={[...cityRows].sort((a, b) => Number(a.nightMarginPerOrder) - Number(b.nightMarginPerOrder))}>
                    <CartesianGrid strokeDasharray="3 3" />
                    <XAxis dataKey="city" />
                    <YAxis tickFormatter={v => `₹${v}`} />
                    <Tooltip formatter={v => fmtInr(v, 2)} />
                    <ReferenceLine y={0} stroke="var(--chart-axis)" />
                    <Bar dataKey="nightMarginPerOrder" name="Night CM / Order" radius={[4, 4, 0, 0]} animationDuration={600}>
                      {[...cityRows].sort((a, b) => Number(a.nightMarginPerOrder) - Number(b.nightMarginPerOrder)).map(c => (
                        <Cell key={c.city} fill={Number(c.nightMarginPerOrder) < 0 ? 'var(--color-danger)' : 'var(--color-success)'} />
                      ))}
                    </Bar>
                  </BarChart>
                </ResponsiveContainer>
                )}
              </div>
            </ChartCard>
          </div>

          <div className="z-col-4">
            <ChartCard title="Hour Band Profitability (CM / Order)" subtitle="Fixed cost split across 4 night hours (₹575/hr)">
              <div className="z-chart-box-sm">
                {byHour === null ? (
                  <SectionSkeleton height="100%" />
                ) : (
                <ResponsiveContainer width="100%" height="100%">
                  <BarChart data={hourData.byHourBand || []}>
                    <CartesianGrid strokeDasharray="3 3" />
                    <XAxis dataKey="hourBand" />
                    <YAxis tickFormatter={v => `₹${v}`} />
                    <Tooltip formatter={v => fmtInr(v, 2)} />
                    <ReferenceLine y={0} stroke="var(--chart-axis)" />
                    <Bar dataKey="marginPerOrder" name="CM / Order" radius={[4, 4, 0, 0]} animationDuration={600}>
                      {(hourData.byHourBand || []).map(b => (
                        <Cell key={b.hourBand} fill={Number(b.marginPerOrder) < 0 ? 'var(--color-danger)' : 'var(--color-success)'} />
                      ))}
                    </Bar>
                  </BarChart>
                </ResponsiveContainer>
                )}
              </div>
            </ChartCard>
          </div>

          <div className="z-col-4">
            <ChartCard title="Hourly Margin / Order (00–23 IST)" subtitle="Granular 24-hour unit margin">
              <div className="z-chart-box-sm">
                {byHour === null ? (
                  <SectionSkeleton height="100%" />
                ) : (
                <ResponsiveContainer width="100%" height="100%">
                  <BarChart data={hourData.byHour || []}>
                    <CartesianGrid strokeDasharray="3 3" />
                    <XAxis dataKey="hour" tickFormatter={h => `${String(h).padStart(2, '0')}h`} />
                    <YAxis tickFormatter={v => `₹${v}`} />
                    <Tooltip formatter={v => fmtInr(v, 2)} />
                    <ReferenceLine y={0} stroke="var(--chart-axis)" />
                    <Bar dataKey="marginPerOrder" name="CM / Order" animationDuration={600}>
                      {(hourData.byHour || []).map(h => (
                        <Cell key={h.hour} fill={Number(h.marginPerOrder) < 0 ? 'var(--color-danger)' : 'var(--chart-primary)'} />
                      ))}
                    </Bar>
                  </BarChart>
                </ResponsiveContainer>
                )}
              </div>
            </ChartCard>
          </div>
        </div>
      </RevealSection>

      <RevealSection delay={0.07}>
        <ChartCard title="Store-Wise Profitability" subtitle="Searchable, sortable, and paginated store unit economics">
          <DataTable
            rowKey="storeId"
            rows={storeRows}
            searchable
            searchPlaceholder="Filter stores by ID or city..."
            pageSize={10}
            columns={[
              { key: 'storeId', label: 'Store ID', cellClass: 'z-mono font-semibold' },
              { key: 'city', label: 'City' },
              { key: 'nightEnabled', label: 'Night', render: s => Number(s.nightEnabled) === 1 ? <span className="z-badge z-badge-info">Yes</span> : <span className="z-badge z-badge-neutral">No</span> },
              { key: 'orders', label: 'Orders', align: 'right', render: s => fmtNumber(s.orders) },
              { key: 'netRevenue', label: 'Net Revenue', align: 'right', render: s => fmtInr(s.netRevenue) },
              { key: 'varCost', label: 'Rider + Pkg', align: 'right', sortValue: s => Number(s.riderCost) + Number(s.packagingCost), render: s => fmtInr(Number(s.riderCost) + Number(s.packagingCost)) },
              { key: 'storeNightCost', label: 'Night Fixed', align: 'right', render: s => fmtInr(s.storeNightCost) },
              {
                key: 'contributionMargin',
                label: 'Total CM',
                align: 'right',
                cellClass: 'font-semibold',
                style: s => ({ color: Number(s.contributionMargin) >= 0 ? 'var(--color-success)' : 'var(--color-danger)' }),
                render: s => fmtInr(s.contributionMargin),
              },
              { key: 'marginPerOrder', label: 'CM / Ord', align: 'right', render: s => fmtInr(s.marginPerOrder, 2) },
              {
                key: 'nightMarginPerOrder',
                label: 'Night CM / Ord',
                align: 'right',
                cellClass: 'font-semibold',
                style: s => ({ color: Number(s.nightMarginPerOrder) < 0 ? 'var(--color-danger)' : 'var(--color-success)' }),
                render: s => Number(s.nightEnabled) === 1 ? fmtInr(s.nightMarginPerOrder, 2) : '—',
              },
            ]}
          />
        </ChartCard>
      </RevealSection>

      <RevealSection delay={0.09}>
        <ChartCard
          title="What-If Night Profitability Simulator"
          subtitle="Adjust delivery fees, rider payouts, discounts, volume, and store operating costs to test break-even levers"
          action={<span className="z-badge z-badge-warning"><SlidersHorizontal className="h-3 w-3" /> SIMULATION (Not Actuals)</span>}
        >
          <div className="z-grid-12 items-start">
            <div className="z-col-8 grid grid-cols-1 sm:grid-cols-2 gap-4">
              <Slider label={`Delivery Fee: ₹${sim.deliveryFeeInr}`} min={0} max={60} step={5} value={sim.deliveryFeeInr} onChange={v => setSim(s => ({ ...s, deliveryFeeInr: v }))} />
              <Slider label={`Rider Cost Change: ${sim.riderCostChangePct > 0 ? '+' : ''}${sim.riderCostChangePct}%`} min={-40} max={40} step={5} value={sim.riderCostChangePct} onChange={v => setSim(s => ({ ...s, riderCostChangePct: v }))} />
              <Slider label={`Discount Change: ${sim.discountPctChange > 0 ? '+' : ''}${sim.discountPctChange}%`} min={-100} max={50} step={10} value={sim.discountPctChange} onChange={v => setSim(s => ({ ...s, discountPctChange: v }))} />
              <Slider label={`Night Volume Change: ${sim.nightVolumeChangePct > 0 ? '+' : ''}${sim.nightVolumeChangePct}%`} min={-50} max={100} step={10} value={sim.nightVolumeChangePct} onChange={v => setSim(s => ({ ...s, nightVolumeChangePct: v }))} />
              <Slider label={`Store Operating Cost Change: ${sim.storeCostChangePct > 0 ? '+' : ''}${sim.storeCostChangePct}%`} min={-50} max={50} step={5} value={sim.storeCostChangePct} onChange={v => setSim(s => ({ ...s, storeCostChangePct: v }))} />
              <div>
                <label className="block text-xs font-medium mb-1.5" style={{ color: 'var(--text-secondary)' }}>Target City</label>
                <select value={sim.city} onChange={e => setSim(s => ({ ...s, city: e.target.value }))} className="z-select w-full">
                  <option value="ALL">All 4 Cities</option>
                  {cityRows.map(c => <option key={c.city} value={c.city}>{c.city}</option>)}
                </select>
              </div>
            </div>

            {simError && (
              <div className="z-col-4 rounded-lg p-3 text-xs" style={{ backgroundColor: 'var(--color-danger-soft)', color: 'var(--color-danger)' }}>
                Simulation error: {simError}
              </div>
            )}

            {simResult?.simulated && !simError && (
              <div className="z-col-4 rounded-lg p-4 space-y-2.5" style={{ backgroundColor: 'var(--bg-primary)', border: '1px solid var(--border-color)' }}>
                <div className="z-kpi-label">Projected Night P&amp;L</div>
                <div className="flex justify-between text-xs">
                  <span style={{ color: 'var(--text-secondary)' }}>Baseline CM</span>
                  <span className="font-medium tabular-nums">{fmtInr(simResult.baseline.contributionMargin)}</span>
                </div>
                <div className="flex justify-between text-xs">
                  <span style={{ color: 'var(--text-secondary)' }}>Simulated CM</span>
                  <span className="font-bold tabular-nums" style={{ color: simResult.simulated.isProfitable ? 'var(--color-success)' : 'var(--color-danger)' }}>
                    {fmtInr(simResult.simulated.contributionMargin)}
                  </span>
                </div>
                <div className="pt-2 flex justify-between text-xs" style={{ borderTop: '1px solid var(--border-color)' }}>
                  <span style={{ color: 'var(--text-secondary)' }}>Projected CM / Order</span>
                  <span className="font-bold tabular-nums" style={{ color: simResult.simulated.isProfitable ? 'var(--color-success)' : 'var(--color-danger)' }}>
                    {fmtInr(simResult.simulated.marginPerOrder, 2)}
                  </span>
                </div>
                <div className="flex justify-between text-xs" style={{ color: 'var(--text-secondary)' }}>
                  <span>Delta vs Baseline</span>
                  <span className="font-semibold tabular-nums">
                    {Number(simResult.deltaContributionMargin) >= 0 ? '+' : ''}{fmtInr(simResult.deltaContributionMargin)}
                  </span>
                </div>
              </div>
            )}
          </div>
        </ChartCard>
      </RevealSection>
    </div>
  )
}

function Slider({ label, min, max, step, value, onChange }) {
  return (
    <div>
      <label className="block text-xs font-medium mb-1.5" style={{ color: 'var(--text-primary)' }}>{label}</label>
      <input type="range" min={min} max={max} step={step} value={value} onChange={e => onChange(Number(e.target.value))} className="z-range" />
    </div>
  )
}
