import React, { useEffect, useState } from 'react'
import {
  ResponsiveContainer, BarChart, Bar, ComposedChart, Line, PieChart, Pie,
  XAxis, YAxis, CartesianGrid, Tooltip, Legend, Cell
} from 'recharts'
import { Search, ChevronLeft, ChevronRight, Moon, Sun, TrendingUp, AlertTriangle } from 'lucide-react'
import { zipptoApi, isAbortError } from '../services/api'
import { useFilters } from '../context/FilterContext'
import { KpiCard, ChartCard, LoadingState, ErrorState, EmptyState, PageHeader, SectionSkeleton } from '../components/UiPrimitives'
import { StaggerGrid, StaggerItem, RevealSection } from '../components/MotionPrimitives'
import { DataTable } from '../components/DataTable'
import { fmtNumber, fmtInr, fmtInrCompact, fmtPct } from '../utils/format'

export default function NightVsDayPage() {
  const { filters, resetFilters } = useFilters()
  const [nvd, setNvd] = useState(null)
  const [hourly, setHourly] = useState(null)
  const [weekly, setWeekly] = useState(null)
  const [delivery, setDelivery] = useState(null)
  const [ordersPage, setOrdersPage] = useState({ content: [], page: 0, totalPages: 0, totalElements: 0 })
  const [ordersError, setOrdersError] = useState(null)
  const [search, setSearch] = useState('')
  const [debouncedSearch, setDebouncedSearch] = useState('')
  const [page, setPage] = useState(0)
  const [loading, setLoading] = useState(true)
  const [refreshing, setRefreshing] = useState(false)
  const [error, setError] = useState(null)
  const [lastUpdated, setLastUpdated] = useState(null)

  useEffect(() => {
    const t = setTimeout(() => setDebouncedSearch(search), 250)
    return () => clearTimeout(t)
  }, [search])

  const load = (signal) => {
    if (!nvd) setLoading(true)
    setRefreshing(true)
    setError(null)

    const pNvd = zipptoApi.getNightVsDay(filters, signal)
      .then(a => {
        if (signal?.aborted) return
        setNvd(a)
        setLoading(false)
        setLastUpdated(new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', second: '2-digit' }))
      })
      .catch(e => {
        if (!isAbortError(e)) {
          setError(e?.response?.data?.message || e.message)
          setLoading(false)
        }
      })

    const pHourly = zipptoApi.getHourlyPerformance(filters, signal).then(b => { if (!signal?.aborted) setHourly(b) }).catch(() => {})
    const pWeekly = zipptoApi.getWeeklyPerformance(filters, signal).then(w => { if (!signal?.aborted) setWeekly(w) }).catch(() => {})
    const pDel = zipptoApi.getOnTimePerformance(filters, signal).then(c => { if (!signal?.aborted) setDelivery(c) }).catch(() => {})

    Promise.allSettled([pNvd, pHourly, pWeekly, pDel]).then(() => {
      if (!signal?.aborted) setRefreshing(false)
    })
  }

  useEffect(() => {
    const controller = new AbortController()
    load(controller.signal)
    setPage(0)
    return () => controller.abort()
  }, [JSON.stringify(filters)])

  useEffect(() => {
    const controller = new AbortController()
    setOrdersError(null)
    zipptoApi.getOrders({ ...filters, page, size: 10, search: debouncedSearch }, controller.signal)
      .then(data => { if (!controller.signal.aborted) setOrdersPage(data) })
      .catch(e => { if (!isAbortError(e)) setOrdersError(e?.response?.data?.message || e.message) })
    return () => controller.abort()
  }, [JSON.stringify(filters), page, debouncedSearch])

  if (loading && !nvd) return <LoadingState label="Loading Night vs Day comparison..." />
  if (error && !nvd) return <ErrorState message={error} onRetry={() => load()} />
  if (!nvd || nvd.totalOrders === 0) {
    return <EmptyState title="No orders match the current filters" onAction={resetFilters} />
  }

  const night = nvd?.segments?.find(s => s.segment === 'NIGHT') || {}
  const day = nvd?.segments?.find(s => s.segment === 'DAY') || {}

  const sharePie = [
    { name: 'Night (00–04 IST)', value: Number(night.orders || 0), color: 'var(--chart-primary)' },
    { name: 'Day (All Other)', value: Number(day.orders || 0), color: 'var(--chart-secondary)' },
  ]

  const comparisonRows = [
    { metric: 'Delivered Orders', night: fmtNumber(night.orders), day: fmtNumber(day.orders), nRaw: night.orders, dRaw: day.orders },
    { metric: 'Order Share (%)', night: fmtPct(night.orderSharePct), day: fmtPct(day.orderSharePct), nRaw: night.orderSharePct, dRaw: day.orderSharePct },
    { metric: 'Gross GMV', night: fmtInr(night.grossGmv), day: fmtInr(day.grossGmv), nRaw: night.grossGmv, dRaw: day.grossGmv },
    { metric: 'Net GMV (GMV − Refunds)', night: fmtInr(night.netGmv), day: fmtInr(day.netGmv), nRaw: night.netGmv, dRaw: day.netGmv },
    { metric: 'Net Revenue [22%×(GMV−Disc)+Fee]', night: fmtInr(night.netRevenue), day: fmtInr(day.netRevenue), nRaw: night.netRevenue, dRaw: day.netRevenue },
    { metric: 'Average Order Value (GMV)', night: fmtInr(night.aov, 2), day: fmtInr(day.aov, 2), nRaw: night.aov, dRaw: day.aov },
    { metric: 'Average Discount / Order', night: fmtInr(night.avgDiscount, 2), day: fmtInr(day.avgDiscount, 2), nRaw: night.avgDiscount, dRaw: day.avgDiscount },
    { metric: 'Average Delivery Fee / Order', night: fmtInr(night.avgDeliveryFee, 2), day: fmtInr(day.avgDeliveryFee, 2), nRaw: night.avgDeliveryFee, dRaw: day.avgDeliveryFee },
    { metric: 'Promo Usage Rate', night: fmtPct(night.promoUsagePct), day: fmtPct(day.promoUsagePct), nRaw: night.promoUsagePct, dRaw: day.promoUsagePct },
    { metric: 'Avg Actual Delivery Time', night: night.avgDeliveredMinutes ? `${night.avgDeliveredMinutes} min` : '—', day: day.avgDeliveredMinutes ? `${day.avgDeliveredMinutes} min` : '—', nRaw: night.avgDeliveredMinutes, dRaw: day.avgDeliveredMinutes },
    { metric: 'On-Time Delivery %', night: fmtPct(night.onTimePct), day: fmtPct(day.onTimePct), nRaw: night.onTimePct, dRaw: day.onTimePct },
    { metric: 'Refund Rate (% of GMV)', night: fmtPct(night.refundRatePct), day: fmtPct(day.refundRatePct), nRaw: night.refundRatePct, dRaw: day.refundRatePct },
    { metric: 'Customer Repeat Rate (≥2 orders)', night: fmtPct(night.repeatRatePct), day: fmtPct(day.repeatRatePct), nRaw: night.repeatRatePct, dRaw: day.repeatRatePct },
  ]

  return (
    <div className="z-page-stack">
      <PageHeader
        title="Night vs Day Analytics"
        subtitle="Operational and revenue comparison between Night Owl (00:00–03:59 IST) and Daytime (04:00–23:59 IST) delivered orders"
        badge={refreshing ? <span className="z-badge z-badge-info">Updating…</span> : (lastUpdated ? <span className="z-badge z-badge-neutral">Synced {lastUpdated}</span> : null)}
      />

      <StaggerGrid>
        <StaggerItem>
          <KpiCard
            title="Night Order Volume"
            value={fmtNumber(night.orders)}
            rawValue={night.orders}
            formatter={v => fmtNumber(Math.round(v))}
            badge={fmtPct(night.orderSharePct)}
            badgeTone="info"
            subtitle={`Net Rev: ${fmtInrCompact(night.netRevenue)} · ${fmtNumber(night.uniqueCustomers)} buyers`}
            tooltip="Orders placed between 00:00:00 and 03:59:59 IST after UTC conversion."
            icon={Moon}
          />
        </StaggerItem>
        <StaggerItem>
          <KpiCard
            title="Day Order Volume"
            value={fmtNumber(day.orders)}
            rawValue={day.orders}
            formatter={v => fmtNumber(Math.round(v))}
            badge={fmtPct(day.orderSharePct)}
            subtitle={`Net Rev: ${fmtInrCompact(day.netRevenue)} · ${fmtNumber(day.uniqueCustomers)} buyers`}
            tooltip="Orders placed between 04:00:00 and 23:59:59 IST."
            icon={Sun}
          />
        </StaggerItem>
        <StaggerItem>
          <KpiCard
            title="AOV (Night vs Day)"
            value={fmtInr(night.aov, 2)}
            rawValue={night.aov}
            formatter={v => fmtInr(v, 2)}
            subtitle={`Day AOV: ${fmtInr(day.aov, 2)} · Repeat: ${fmtPct(night.repeatRatePct)} vs ${fmtPct(day.repeatRatePct)}`}
            tooltip="Average GMV per delivered order for Night vs Day segments."
            icon={TrendingUp}
          />
        </StaggerItem>
        <StaggerItem>
          <KpiCard
            title="Refund Rate (Night vs Day)"
            value={fmtPct(night.refundRatePct)}
            rawValue={night.refundRatePct}
            formatter={v => fmtPct(v)}
            badge={Number(night.refundRatePct) > Number(day.refundRatePct) ? 'Higher at Night' : 'Lower at Night'}
            badgeTone={Number(night.refundRatePct) > Number(day.refundRatePct) ? 'warning' : 'positive'}
            subtitle={`Day refund rate: ${fmtPct(day.refundRatePct)} · SLA: ${fmtPct(night.onTimePct)} vs ${fmtPct(day.onTimePct)}`}
            tooltip="Refunded GMV divided by total GMV, attributed to the parent order's IST timestamp."
            icon={AlertTriangle}
          />
        </StaggerItem>
      </StaggerGrid>

      <RevealSection>
        <div className="z-grid-12">
          <div className="z-col-8">
            <ChartCard title="Night vs Day Metric Comparison" subtitle="Sortable operational & financial comparison (INR)">
              <DataTable
                rowKey="metric"
                rows={comparisonRows}
                columns={[
                  { key: 'metric', label: 'Metric', cellClass: 'font-medium' },
                  { key: 'night', label: 'Night (00–04 IST)', align: 'right', sortValue: r => r.nRaw, render: r => <span className="font-semibold" style={{ color: 'var(--accent-primary)' }}>{r.night}</span> },
                  { key: 'day', label: 'Day (All Other)', align: 'right', sortValue: r => r.dRaw, render: r => r.day },
                ]}
              />
            </ChartCard>
          </div>

          <div className="z-col-4">
            <ChartCard title="Order Volume Split" subtitle="Share of filtered delivered orders">
              <div className="z-chart-box">
                <ResponsiveContainer width="100%" height="100%">
                  <PieChart>
                    <Pie
                      data={sharePie}
                      dataKey="value"
                      nameKey="name"
                      cx="50%"
                      cy="48%"
                      innerRadius={56}
                      outerRadius={88}
                      paddingAngle={3}
                      animationDuration={650}
                    >
                      {sharePie.map(s => <Cell key={s.name} fill={s.color} />)}
                    </Pie>
                    <Tooltip formatter={v => fmtNumber(v)} />
                    <Legend />
                  </PieChart>
                </ResponsiveContainer>
              </div>
            </ChartCard>
          </div>
        </div>
      </RevealSection>

      <RevealSection delay={0.05}>
        <div className="z-grid-12">
          <div className="z-col-6">
            <ChartCard title="Hourly Order Distribution & Rider Cost" subtitle="Night hours (00–03 IST) incur ₹58/order vs ₹42 (04–05, 22–23) & ₹34 (06–21) daytime">
              <div className="z-chart-box">
                {hourly === null ? (
                  <SectionSkeleton height="100%" />
                ) : (
                <ResponsiveContainer width="100%" height="100%">
                  <ComposedChart data={hourly}>
                    <CartesianGrid strokeDasharray="3 3" />
                    <XAxis dataKey="hour" tickFormatter={h => `${String(h).padStart(2, '0')}h`} />
                    <YAxis yAxisId="left" />
                    <YAxis yAxisId="right" orientation="right" tickFormatter={v => `₹${v}`} />
                    <Tooltip />
                    <Legend />
                    <Bar yAxisId="left" dataKey="orders" name="Orders" animationDuration={600}>
                      {hourly.map(h => <Cell key={h.hour} fill={Number(h.isNight) === 1 ? 'var(--chart-primary)' : 'var(--chart-muted)'} />)}
                    </Bar>
                    <Line yAxisId="right" type="stepAfter" dataKey="riderCostPerOrder" name="Rider Cost (₹)" stroke="var(--chart-secondary)" strokeWidth={2} dot={false} />
                  </ComposedChart>
                </ResponsiveContainer>
                )}
              </div>
            </ChartCard>
          </div>

          <div className="z-col-6">
            <ChartCard title="Week-Wise Night vs Day Volume & Night Share %" subtitle="Weekly order volume split and night share progression">
              <div className="z-chart-box">
                <ResponsiveContainer width="100%" height="100%">
                  <ComposedChart data={weekly}>
                    <CartesianGrid strokeDasharray="3 3" />
                    <XAxis dataKey="weekNumber" tickFormatter={w => `W${w}`} />
                    <YAxis yAxisId="left" />
                    <YAxis yAxisId="right" orientation="right" tickFormatter={v => `${v}%`} />
                    <Tooltip />
                    <Legend />
                    <Bar yAxisId="left" dataKey="dayOrders" name="Day Orders" stackId="s" fill="var(--chart-muted)" />
                    <Bar yAxisId="left" dataKey="nightOrders" name="Night Orders" stackId="s" fill="var(--chart-primary)" radius={[3, 3, 0, 0]} />
                    <Line yAxisId="right" type="monotone" dataKey="nightSharePct" name="Night Share %" stroke="var(--color-success)" strokeWidth={2} />
                  </ComposedChart>
                </ResponsiveContainer>
              </div>
            </ChartCard>
          </div>
        </div>
      </RevealSection>

      <RevealSection delay={0.06}>
        <ChartCard title="On-Time Delivery % by Hour (IST)" subtitle="Delivered within promised minutes (15m night, 10m day)">
          <div className="z-chart-box-sm">
            <ResponsiveContainer width="100%" height="100%">
              <BarChart data={delivery?.byHour || []}>
                <CartesianGrid strokeDasharray="3 3" />
                <XAxis dataKey="hour" tickFormatter={h => `${String(h).padStart(2, '0')}h`} />
                <YAxis domain={[0, 100]} tickFormatter={v => `${v}%`} />
                <Tooltip formatter={v => fmtPct(v)} />
                <Bar dataKey="onTimePct" name="On-Time %" radius={[3, 3, 0, 0]} animationDuration={600}>
                  {(delivery?.byHour || []).map(h => (
                    <Cell key={h.hour} fill={Number(h.isNight) === 1 ? 'var(--color-success)' : 'var(--chart-secondary)'} />
                  ))}
                </Bar>
              </BarChart>
            </ResponsiveContainer>
          </div>
        </ChartCard>
      </RevealSection>

      <RevealSection delay={0.08}>
        <ChartCard
          title="Cleaned Orders Explorer"
          subtitle={`Inspecting ${fmtNumber(ordersPage.totalElements)} matching cleaned delivered orders`}
          action={
            <div className="z-search-wrap">
              <Search className="h-3.5 w-3.5 z-search-icon" />
              <input
                value={search}
                onChange={e => { setSearch(e.target.value); setPage(0) }}
                placeholder="Search order, customer, store ID..."
                className="z-input z-search-input"
              />
            </div>
          }
        >
          {ordersError ? (
            <ErrorState message={ordersError} onRetry={() => setPage(p => p)} />
          ) : (
          <div className="z-table-wrap">
            <table className="z-table">
              <thead>
                <tr>
                  <th>Order ID</th>
                  <th>Timestamp (IST)</th>
                  <th>City / Store</th>
                  <th>Segment</th>
                  <th>Exp. Arm</th>
                  <th className="z-num">GMV</th>
                  <th className="z-num">Del. Fee</th>
                  <th className="z-num">SLA</th>
                  <th className="z-num">Refund</th>
                </tr>
              </thead>
              <tbody>
                {ordersPage.content.map(o => (
                  <tr key={o.orderId}>
                    <td className="z-mono font-semibold">{o.orderId}</td>
                    <td style={{ color: 'var(--text-secondary)' }}>
                      {String(o.createdAtIst).replace('T', ' ').slice(0, 19)}
                      {Number(o.wasUtc) === 1 && <span className="z-badge z-badge-warning ml-1.5">UTC→IST</span>}
                    </td>
                    <td>{o.city} · <span className="z-mono">{o.storeId}</span></td>
                    <td>
                      <span className={`z-badge ${Number(o.isNight) === 1 ? 'z-badge-info' : 'z-badge-neutral'}`}>
                        {Number(o.isNight) === 1 ? 'NIGHT' : 'DAY'}
                      </span>
                    </td>
                    <td>{o.experimentGroup || '—'}</td>
                    <td className="z-num font-medium">{fmtInr(o.gmv, 2)}</td>
                    <td className="z-num">{fmtInr(o.deliveryFee, 0)}</td>
                    <td className="z-num">
                      <span style={{ color: Number(o.isOnTime) === 1 ? 'var(--color-success)' : 'var(--color-danger)' }}>
                        {o.deliveredMinutes}m / {o.promisedMinutes}m
                      </span>
                    </td>
                    <td className="z-num" style={{ color: 'var(--color-warning)' }}>
                      {Number(o.refundAmount) > 0 ? fmtInr(o.refundAmount, 2) : '—'}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          )}
          <div className="z-pagination">
            <span>Page {ordersPage.page + 1} of {Math.max(1, ordersPage.totalPages)}</span>
            <div className="flex items-center gap-1.5">
              <button disabled={page <= 0} onClick={() => setPage(p => Math.max(0, p - 1))} className="z-icon-btn" aria-label="Previous page">
                <ChevronLeft className="h-3.5 w-3.5" />
              </button>
              <button disabled={page + 1 >= ordersPage.totalPages} onClick={() => setPage(p => p + 1)} className="z-icon-btn" aria-label="Next page">
                <ChevronRight className="h-3.5 w-3.5" />
              </button>
            </div>
          </div>
        </ChartCard>
      </RevealSection>
    </div>
  )
}
