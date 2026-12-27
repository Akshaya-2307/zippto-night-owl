import React, { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import {
  ResponsiveContainer, ComposedChart, BarChart, Bar, Line, AreaChart, Area,
  XAxis, YAxis, CartesianGrid, Tooltip, Legend, Cell, ReferenceLine
} from 'recharts'
import {
  ShoppingBag, IndianRupee, TrendingUp, Moon, Users, Clock, AlertCircle,
  Wallet, Lightbulb, ShieldAlert, Sparkles, FileText
} from 'lucide-react'
import { zipptoApi, isAbortError } from '../services/api'
import { useFilters } from '../context/FilterContext'
import { KpiCard, ChartCard, LoadingState, ErrorState, EmptyState, SectionSkeleton } from '../components/UiPrimitives'
import { StaggerGrid, StaggerItem, RevealSection } from '../components/MotionPrimitives'
import { fmtNumber, fmtInr, fmtInrCompact, fmtPct, fmtSignedPct } from '../utils/format'

const CITY_COLORS = { Bengaluru: 'var(--chart-primary)', Mumbai: 'var(--chart-secondary)', Gurugram: 'var(--color-warning)', Hyderabad: 'var(--color-success)' }

export default function ExecutiveDashboard() {
  const { filters, resetFilters } = useFilters()
  const [overview, setOverview] = useState(null)
  const [weekly, setWeekly] = useState(null)
  const [cities, setCities] = useState(null)
  const [hourly, setHourly] = useState(null)
  const [margin, setMargin] = useState(null)
  const [ovLoading, setOvLoading] = useState(true)
  const [chartsLoading, setChartsLoading] = useState(true)
  const [error, setError] = useState(null)
  const [lastUpdated, setLastUpdated] = useState(null)

  const load = async (signal) => {
    setOvLoading(true)
    setChartsLoading(true)
    setError(null)

    const weeklyFilter = { ...filters, period: 'ALL', startDate: '', endDate: '', week: '' }

    // Priority 1: Executive KPIs render immediately without waiting for charts
    const pOverview = zipptoApi.getOverview(filters, signal)
      .then(ov => {
        if (signal?.aborted) return
        setOverview(ov)
        setLastUpdated(new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', second: '2-digit' }))
      })
      .catch(e => {
        if (!isAbortError(e)) setError(e?.response?.data?.message || e.message)
      })
      .finally(() => {
        if (!signal?.aborted) setOvLoading(false)
      })

    // Priority 2 & 3: Main & secondary charts resolve independently in parallel
    const pWeekly = zipptoApi.getWeeklyPerformance(weeklyFilter, signal)
      .then(wk => { if (!signal?.aborted) setWeekly(wk) })
      .catch(() => {})
    const pCities = zipptoApi.getCityPerformance(filters, signal)
      .then(ct => { if (!signal?.aborted) setCities(ct) })
      .catch(() => {})
    const pHourly = zipptoApi.getHourlyPerformance(filters, signal)
      .then(hr => { if (!signal?.aborted) setHourly(hr) })
      .catch(() => {})
    const pMargin = zipptoApi.getContributionMargin(filters, signal)
      .then(cm => { if (!signal?.aborted) setMargin(cm) })
      .catch(() => {})

    Promise.allSettled([pOverview, pWeekly, pCities, pHourly, pMargin]).then(() => {
      if (!signal?.aborted) setChartsLoading(false)
    })
  }

  useEffect(() => {
    const controller = new AbortController()
    load(controller.signal)
    return () => controller.abort()
  }, [JSON.stringify(filters)])

  // Show full-page skeleton ONLY on cold initial load before any Priority 1 data arrives
  if (ovLoading && !overview) return <LoadingState label="Loading priority KPIs..." />
  if (error && !overview) return <ErrorState message={error} onRetry={() => load()} />
  if (!overview || overview.totalDeliveredOrders === 0) {
    return (
      <EmptyState
        title="No delivered orders match the selected filters"
        description="Adjust or reset your global filters, or ensure the Zippto Night Owl dataset has been imported in Data Quality."
        onAction={resetFilters}
      />
    )
  }

  const cmPerOrder = Number(overview.contributionMarginPerOrder)
  const nightCmPerOrder = Number(overview.nightMarginPerOrder)
  const weeklyRows = weekly || []
  const cityRows = cities || []
  const hourlyRows = hourly || []
  const latestWeek = weeklyRows[weeklyRows.length - 1]
  const worstCity = [...cityRows].sort((a, b) => Number(a.nightMarginPerOrder) - Number(b.nightMarginPerOrder))[0]

  const marginWaterfall = (margin?.segments || []).map(s => ({
    segment: s.segment === 'NIGHT' ? 'Night (00–04 IST)' : 'Day (All Other)',
    netRevenue: Number(s.netRevenue),
    totalCost: Number(s.riderCost) + Number(s.packagingCost) + Number(s.storeNightCost),
    contributionMargin: Number(s.contributionMargin),
  }))

  const periodLabel = filters.startDate || filters.endDate
    ? `${filters.startDate || '2026-08-03'} → ${filters.endDate || '2026-11-22'}`
    : filters.period === 'POST_LAUNCH'
    ? 'Since Launch (Weeks 9–16)'
    : filters.period === 'PRE_LAUNCH'
    ? 'Pre-Launch (Weeks 1–8)'
    : 'All 16 Weeks'

  return (
    <div className="z-page-stack">
      <section className="z-welcome-banner">
        <div className="min-w-0">
          <div className="flex items-center gap-2.5 flex-wrap">
            <h1 className="z-page-title">Executive Analytics Dashboard</h1>
            <span className="z-badge z-badge-info">{periodLabel}</span>
            {filters.city !== 'ALL' && <span className="z-badge z-badge-cyan">{filters.city}</span>}
            {filters.experimentGroup !== 'ALL' && <span className="z-badge z-badge-neutral">{filters.experimentGroup}</span>}
            {(ovLoading || chartsLoading)
              ? <span className="z-badge z-badge-info">Updating…</span>
              : (lastUpdated && <span className="z-badge z-badge-neutral">Synced {lastUpdated}</span>)}
          </div>
          <p className="z-page-subtitle">
            Unit economics, delivery SLA, and experiment telemetry across IST-normalized MySQL 8 data.
          </p>
        </div>
        <div className="flex items-center gap-2 flex-wrap shrink-0">
          <Link to="/reports" className="z-btn z-btn-secondary">
            <FileText className="h-3.5 w-3.5" /> Reports &amp; Exports
          </Link>
          <Link to="/ai" className="z-btn z-btn-primary">
            <Sparkles className="h-3.5 w-3.5" /> Ask AI Analytics
          </Link>
        </div>
      </section>

      <StaggerGrid>
        <StaggerItem>
          <KpiCard
            title="Delivered Orders"
            value={fmtNumber(overview.totalDeliveredOrders)}
            rawValue={overview.totalDeliveredOrders}
            formatter={v => fmtNumber(Math.round(v))}
            badge={latestWeek?.ordersWowPct != null ? `W${latestWeek.weekNumber} ${fmtSignedPct(latestWeek.ordersWowPct, 1)}` : undefined}
            badgeTone={latestWeek?.ordersWowPct >= 0 ? 'positive' : 'warning'}
            subtitle={`${fmtNumber(overview.nightOrders)} night · ${fmtNumber(overview.dayOrders)} day`}
            tooltip="Count of deduplicated, non-test DELIVERED orders in IST for the active filter."
            icon={ShoppingBag}
          />
        </StaggerItem>
        <StaggerItem>
          <KpiCard
            title="Total GMV (Gross / Net)"
            value={fmtInrCompact(overview.grossGmv)}
            rawValue={overview.grossGmv}
            formatter={v => fmtInrCompact(v)}
            subtitle={`Net GMV: ${fmtInrCompact(overview.netGmv)} (−${fmtInrCompact(overview.refunds)} refunds)`}
            tooltip="Gross GMV summed across delivered orders; Net GMV subtracts refunds linked by parent order_id."
            icon={IndianRupee}
          />
        </StaggerItem>
        <StaggerItem>
          <KpiCard
            title="Net Revenue"
            value={fmtInrCompact(overview.netRevenue)}
            rawValue={overview.netRevenue}
            formatter={v => fmtInrCompact(v)}
            subtitle={`22% × (GMV − ${fmtInrCompact(overview.discounts)} disc.) + fees`}
            tooltip="Formula from cost_sheet.json: 22% × (GMV − Discount) + Delivery Fee."
            icon={Wallet}
          />
        </StaggerItem>
        <StaggerItem>
          <KpiCard
            title="Average Order Value"
            value={fmtInr(overview.aov, 2)}
            rawValue={overview.aov}
            formatter={v => fmtInr(v, 2)}
            subtitle={`Refund rate: ${fmtPct(overview.refundRatePct)} of GMV`}
            tooltip="Total Gross GMV divided by cleaned delivered orders."
            icon={TrendingUp}
          />
        </StaggerItem>

        <StaggerItem>
          <KpiCard
            title="Contribution Margin / Order"
            value={fmtInr(cmPerOrder, 2)}
            rawValue={cmPerOrder}
            formatter={v => fmtInr(v, 2)}
            badge={cmPerOrder >= 0 ? 'Positive' : 'Negative'}
            badgeTone={cmPerOrder >= 0 ? 'positive' : 'negative'}
            subtitle={`Night: ${fmtInr(nightCmPerOrder, 2)}/ord · Day: ${fmtInr(overview.dayMarginPerOrder, 2)}/ord`}
            tooltip="Net Revenue − Rider Cost − ₹7 Packaging − Allocated Store-Night Fixed Cost (₹2,300/store-night) divided by orders."
            icon={AlertCircle}
          />
        </StaggerItem>
        <StaggerItem>
          <KpiCard
            title="Night Order Share"
            value={fmtPct(overview.nightOrderSharePct)}
            rawValue={overview.nightOrderSharePct}
            formatter={v => fmtPct(v)}
            badge={Number(overview.nightOrders) > 0 ? '00:00–04:00 IST' : 'Pre-Launch'}
            badgeTone="info"
            subtitle={`${fmtNumber(overview.nightOrders)} night orders`}
            tooltip="Share of delivered orders placed between 00:00 and 03:59 IST."
            icon={Moon}
          />
        </StaggerItem>
        <StaggerItem>
          <KpiCard
            title="On-Time Delivery Rate"
            value={fmtPct(overview.onTimePct)}
            rawValue={overview.onTimePct}
            formatter={v => fmtPct(v)}
            badge={Number(overview.onTimePct) >= 75 ? 'On Target' : 'SLA Watch'}
            badgeTone={Number(overview.onTimePct) >= 75 ? 'positive' : 'warning'}
            subtitle="Delivered ≤ promised min (15m night / 10m day)"
            tooltip="Share of delivered orders where delivered_minutes <= promised_minutes."
            icon={Clock}
          />
        </StaggerItem>
        <StaggerItem>
          <KpiCard
            title="Repeat Customer Rate"
            value={fmtPct(overview.repeatRatePct)}
            rawValue={overview.repeatRatePct}
            formatter={v => fmtPct(v)}
            badgeTone="cyan"
            badge={`Night: ${fmtPct(overview.nightRepeatRatePct)}`}
            subtitle={`${fmtNumber(overview.nightRepeatCustomers)} / ${fmtNumber(overview.nightCustomers)} night repeaters`}
            tooltip="Overall repeat = buyers with ≥2 orders / active buyers; Night repeat = buyers with ≥2 night orders / night buyers."
            icon={Users}
          />
        </StaggerItem>
      </StaggerGrid>

      <RevealSection>
        <div className="z-grid-12">
          <div className="z-col-6">
            <ChartCard
              title="Revenue & Net GMV Trend (Weeks 1–16)"
              subtitle="Weekly Net GMV vs Zippto Net Revenue across pre-launch and post-launch periods"
            >
              <div className="z-chart-box">
                {weekly === null ? (
                  <SectionSkeleton height="100%" />
                ) : (
                <ResponsiveContainer width="100%" height="100%">
                  <AreaChart data={weeklyRows} margin={{ top: 18, right: 12, left: 4, bottom: 4 }}>
                    <CartesianGrid strokeDasharray="3 3" vertical={false} />
                    <XAxis dataKey="weekNumber" tickFormatter={w => `W${w}`} />
                    <YAxis tickFormatter={v => fmtInrCompact(v).replace('₹', '')} />
                    <Tooltip formatter={(v, name) => [fmtInr(v, 0), name]} labelFormatter={w => `Week ${w}`} />
                    <Legend />
                    <ReferenceLine x={9} stroke="var(--color-danger)" strokeDasharray="4 4" label={{ value: 'Launch (W9)', position: 'top', fill: 'var(--color-danger)', fontSize: 10 }} />
                    <Area type="monotone" dataKey="netGmv" name="Net GMV" stroke="var(--chart-primary)" fill="var(--chart-primary)" fillOpacity={0.10} strokeWidth={2} animationDuration={650} />
                    <Area type="monotone" dataKey="netRevenue" name="Net Revenue" stroke="var(--chart-secondary)" fill="var(--chart-secondary)" fillOpacity={0.14} strokeWidth={2} animationDuration={750} />
                  </AreaChart>
                </ResponsiveContainer>
                )}
              </div>
            </ChartCard>
          </div>

          <div className="z-col-6">
            <ChartCard
              title="Night vs Day Orders & Weekly Growth (WoW %)"
              subtitle="Stacked order volume with Week-over-Week total order growth %"
            >
              <div className="z-chart-box">
                {weekly === null ? (
                  <SectionSkeleton height="100%" />
                ) : (
                <ResponsiveContainer width="100%" height="100%">
                  <ComposedChart data={weeklyRows} margin={{ top: 14, right: 8, left: 4, bottom: 4 }}>
                    <CartesianGrid strokeDasharray="3 3" vertical={false} />
                    <XAxis dataKey="weekNumber" tickFormatter={w => `W${w}`} />
                    <YAxis yAxisId="left" />
                    <YAxis yAxisId="right" orientation="right" tickFormatter={v => `${v}%`} />
                    <Tooltip
                      formatter={(v, name) => name.includes('%') ? fmtSignedPct(v, 2) : fmtNumber(v)}
                      labelFormatter={w => `Week ${w}`}
                    />
                    <Legend />
                    <ReferenceLine yAxisId="left" x={9} stroke="var(--color-danger)" strokeDasharray="4 4" />
                    <Bar yAxisId="left" dataKey="dayOrders" name="Day Orders" stackId="a" fill="var(--chart-muted)" animationDuration={550} />
                    <Bar yAxisId="left" dataKey="nightOrders" name="Night Orders" stackId="a" fill="var(--chart-primary)" radius={[3, 3, 0, 0]} animationDuration={650} />
                    <Line yAxisId="right" type="monotone" dataKey="ordersWowPct" name="Order Growth WoW %" stroke="var(--chart-secondary)" strokeWidth={2} dot={{ r: 2.5 }} connectNulls animationDuration={700} />
                  </ComposedChart>
                </ResponsiveContainer>
                )}
              </div>
            </ChartCard>
          </div>
        </div>
      </RevealSection>

      <RevealSection delay={0.05}>
        <div className="z-grid-12">
          <div className="z-col-4">
            <ChartCard title="City-Wise Net GMV" subtitle="Ranked by Net GMV (GMV − parent-linked refunds)">
              <div className="z-chart-box-sm">
                {cities === null ? (
                  <SectionSkeleton height="100%" />
                ) : (
                <ResponsiveContainer width="100%" height="100%">
                  <BarChart data={cityRows} margin={{ top: 10, right: 10, left: 2, bottom: 4 }}>
                    <CartesianGrid strokeDasharray="3 3" vertical={false} />
                    <XAxis dataKey="city" />
                    <YAxis tickFormatter={v => fmtInrCompact(v).replace('₹', '')} />
                    <Tooltip formatter={v => fmtInr(v, 0)} />
                    <Bar dataKey="netGmv" name="Net GMV" radius={[4, 4, 0, 0]} animationDuration={600}>
                      {cityRows.map(c => (
                        <Cell key={c.city} fill={CITY_COLORS[c.city] || 'var(--chart-primary)'} />
                      ))}
                    </Bar>
                  </BarChart>
                </ResponsiveContainer>
                )}
              </div>
            </ChartCard>
          </div>

          <div className="z-col-4">
            <ChartCard title="Contribution Margin Analysis" subtitle="Net Revenue vs Costs (incl. ₹2,300/store-night)">
              <div className="z-chart-box-sm">
                {margin === null ? (
                  <SectionSkeleton height="100%" />
                ) : (
                <ResponsiveContainer width="100%" height="100%">
                  <BarChart data={marginWaterfall} margin={{ top: 10, right: 10, left: 2, bottom: 4 }}>
                    <CartesianGrid strokeDasharray="3 3" vertical={false} />
                    <XAxis dataKey="segment" />
                    <YAxis tickFormatter={v => fmtInrCompact(v).replace('₹', '')} />
                    <Tooltip formatter={v => fmtInr(v, 0)} />
                    <Legend />
                    <ReferenceLine y={0} stroke="var(--chart-axis)" />
                    <Bar dataKey="netRevenue" name="Net Revenue" fill="var(--chart-secondary)" radius={[3, 3, 0, 0]} animationDuration={550} />
                    <Bar dataKey="totalCost" name="Total Costs" fill="var(--chart-muted)" radius={[3, 3, 0, 0]} animationDuration={600} />
                    <Bar dataKey="contributionMargin" name="Contribution Margin" fill="var(--chart-primary)" radius={[3, 3, 0, 0]} animationDuration={650} />
                  </BarChart>
                </ResponsiveContainer>
                )}
              </div>
            </ChartCard>
          </div>

          <div className="z-col-4">
            <ChartCard title="Hourly Demand Distribution (IST)" subtitle="Highlighted = Night Owl (00:00–03:59 IST)">
              <div className="z-chart-box-sm">
                {hourly === null ? (
                  <SectionSkeleton height="100%" />
                ) : (
                <ResponsiveContainer width="100%" height="100%">
                  <BarChart data={hourlyRows} margin={{ top: 10, right: 10, left: 0, bottom: 4 }}>
                    <CartesianGrid strokeDasharray="3 3" vertical={false} />
                    <XAxis dataKey="hour" tickFormatter={h => `${String(h).padStart(2, '0')}`} />
                    <YAxis />
                    <Tooltip formatter={v => fmtNumber(v)} labelFormatter={h => `${String(h).padStart(2, '0')}:00 IST`} />
                    <Bar dataKey="orders" name="Delivered Orders" radius={[2, 2, 0, 0]} animationDuration={600}>
                      {hourlyRows.map(h => (
                        <Cell key={h.hour} fill={Number(h.isNight) === 1 ? 'var(--chart-primary)' : 'var(--chart-muted-light)'} />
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

      <RevealSection delay={0.08}>
        <div className="z-grid-12">
          <div className="z-col-6">
            <div className="z-card h-full space-y-3">
              <div className="flex items-center gap-2 z-card-title">
                <Lightbulb className="h-4 w-4" style={{ color: 'var(--accent-primary)' }} />
                Executive Business Insights (Live Data)
              </div>
              <ul className="space-y-2.5 text-xs leading-relaxed m-0 pl-0 list-none" style={{ color: 'var(--text-secondary)' }}>
                <li className="flex gap-2.5">
                  <span className="font-bold" style={{ color: 'var(--accent-primary)' }}>01</span>
                  <span>
                    <strong style={{ color: 'var(--text-primary)' }}>Night Demand &amp; Loyalty:</strong> Night orders represent{' '}
                    <strong style={{ color: 'var(--text-primary)' }}>{fmtPct(overview.nightOrderSharePct)}</strong> of filtered volume ({fmtNumber(overview.nightOrders)} orders), with{' '}
                    <strong style={{ color: 'var(--text-primary)' }}>{fmtPct(overview.nightRepeatRatePct)}</strong> night repeat rate.
                  </span>
                </li>
                <li className="flex gap-2.5">
                  <span className="font-bold" style={{ color: 'var(--accent-primary)' }}>02</span>
                  <span>
                    <strong style={{ color: 'var(--text-primary)' }}>Unit Economics Divergence:</strong> Night contribution margin is{' '}
                    <strong style={{ color: nightCmPerOrder < 0 ? 'var(--color-danger)' : 'var(--color-success)' }}>
                      {fmtInr(nightCmPerOrder, 2)}/order
                    </strong>{' '}
                    (total {fmtInrCompact(overview.nightContributionMargin)}), vs{' '}
                    <strong style={{ color: 'var(--color-success)' }}>{fmtInr(overview.dayMarginPerOrder, 2)}/order</strong>{' '}
                    during daytime due to ₹58/order rider payout and {fmtInrCompact(overview.storeNightFixedCost)} fixed store-night burn.
                  </span>
                </li>
                {worstCity && (
                  <li className="flex gap-2.5">
                    <span className="font-bold" style={{ color: 'var(--accent-primary)' }}>03</span>
                    <span>
                      <strong style={{ color: 'var(--text-primary)' }}>Geographic Concentration:</strong>{' '}
                      <strong style={{ color: 'var(--text-primary)' }}>{worstCity.city}</strong> has the weakest night margin at{' '}
                      <strong style={{ color: 'var(--color-danger)' }}>{fmtInr(worstCity.nightMarginPerOrder, 2)}/night order</strong>, while{' '}
                      <strong style={{ color: 'var(--text-primary)' }}>{cityRows[0]?.city}</strong> leads Net GMV at{' '}
                      <strong style={{ color: 'var(--text-primary)' }}>{fmtInrCompact(cityRows[0]?.netGmv)}</strong>.
                    </span>
                  </li>
                )}
              </ul>
            </div>
          </div>

          <div className="z-col-6">
            <div className="z-decision-panel h-full flex flex-col justify-between gap-3">
              <div className="flex items-center justify-between gap-2 flex-wrap">
                <div className="flex items-center gap-2 text-sm font-semibold text-white">
                  <ShieldAlert className="h-4 w-4 text-cyan-400" />
                  Executive Decision Summary
                </div>
                <span className="z-badge z-badge-cyan">RESTRUCTURE &amp; REPRICE</span>
              </div>
              <p className="text-xs text-slate-300 leading-relaxed m-0">
                Do <strong>not</strong> shut down Night Owl outright, and immediately end unconditional ₹0 night delivery.
                Peak midnight demand (00:00–01:00 IST) is margin-positive and night repeat rates ({fmtPct(overview.nightRepeatRatePct)}) prove real habit formation,
                while 02:00–04:00 IST low-density hours, free-delivery waivers, and under-utilized stores drive avoidable losses.
              </p>
              <div className="grid grid-cols-3 gap-2 text-[11px]">
                <div className="z-decision-tile">
                  <div className="text-slate-400">Pricing Lever</div>
                  <div className="font-semibold text-white mt-0.5">Retain ₹25 / Min Basket</div>
                </div>
                <div className="z-decision-tile">
                  <div className="text-slate-400">Hours Lever</div>
                  <div className="font-semibold text-white mt-0.5">Review 02–04 IST</div>
                </div>
                <div className="z-decision-tile">
                  <div className="text-slate-400">Hub Footprint</div>
                  <div className="font-semibold text-white mt-0.5">Consolidate Hubs</div>
                </div>
              </div>
            </div>
          </div>
        </div>
      </RevealSection>
    </div>
  )
}
