import React, { useEffect, useState } from 'react'
import {
  ResponsiveContainer, BarChart, Bar, XAxis, YAxis, CartesianGrid, Tooltip, Legend, Cell, ReferenceLine
} from 'recharts'
import { zipptoApi, isAbortError } from '../services/api'
import { useFilters } from '../context/FilterContext'
import { ChartCard, LoadingState, ErrorState, EmptyState, PageHeader } from '../components/UiPrimitives'
import { RevealSection } from '../components/MotionPrimitives'
import { DataTable } from '../components/DataTable'
import { fmtNumber, fmtInr, fmtInrCompact, fmtPct } from '../utils/format'

export default function CityPerformancePage() {
  const { filters, updateFilter, resetFilters } = useFilters()
  const [cities, setCities] = useState([])
  const [stores, setStores] = useState([])
  const [loading, setLoading] = useState(true)
  const [refreshing, setRefreshing] = useState(false)
  const [error, setError] = useState(null)
  const [lastUpdated, setLastUpdated] = useState(null)

  const load = (signal) => {
    if (!cities.length) setLoading(true)
    setRefreshing(true)
    setError(null)

    const pCities = zipptoApi.getMarginByCity(filters, signal)
      .then(c => {
        if (signal?.aborted) return
        setCities(c)
        setLoading(false)
        setLastUpdated(new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', second: '2-digit' }))
      })
      .catch(e => {
        if (!isAbortError(e)) { setError(e?.response?.data?.message || e.message); setLoading(false) }
      })

    const pStores = zipptoApi.getMarginByStore(filters, signal)
      .then(s => { if (!signal?.aborted) setStores(s) })
      .catch(() => {})

    Promise.allSettled([pCities, pStores]).then(() => {
      if (!signal?.aborted) setRefreshing(false)
    })
  }

  useEffect(() => {
    const controller = new AbortController()
    load(controller.signal)
    return () => controller.abort()
  }, [JSON.stringify(filters)])

  if (loading && !cities.length) return <LoadingState />
  if (error && !cities.length) return <ErrorState message={error} onRetry={() => load()} />
  if (!cities.length) {
    return <EmptyState title="No city metrics match your filters" onAction={resetFilters} />
  }

  const sortedByNightMargin = [...cities].sort((a, b) => Number(a.nightMarginPerOrder) - Number(b.nightMarginPerOrder))

  return (
    <div className="z-page-stack">
      <PageHeader
        title="City Analytics & Store Drill-Down"
        subtitle="Comparing Bengaluru, Mumbai, Gurugram, and Hyderabad across volume, Net GMV, Net Revenue, Night CM, SLA, Refunds, and Repeat Rate"
        badge={refreshing ? <span className="z-badge z-badge-info">Updating…</span> : (lastUpdated ? <span className="z-badge z-badge-neutral">Synced {lastUpdated}</span> : null)}
      />

      <RevealSection>
        <div className="z-grid-12">
          <div className="z-col-6">
            <ChartCard title="City Net GMV & Net Revenue Ranking" subtitle="Q2: Gross GMV minus parent-linked refunds vs Net Revenue">
              <div className="z-chart-box">
                <ResponsiveContainer width="100%" height="100%">
                  <BarChart data={cities}>
                    <CartesianGrid strokeDasharray="3 3" />
                    <XAxis dataKey="city" />
                    <YAxis tickFormatter={v => fmtInrCompact(v).replace('₹', '')} />
                    <Tooltip formatter={v => fmtInr(v, 0)} />
                    <Legend />
                    <Bar dataKey="netGmv" name="Net GMV" fill="var(--chart-primary)" radius={[4, 4, 0, 0]} animationDuration={600} />
                    <Bar dataKey="netRevenue" name="Net Revenue" fill="var(--chart-secondary)" radius={[4, 4, 0, 0]} animationDuration={650} />
                  </BarChart>
                </ResponsiveContainer>
              </div>
            </ChartCard>
          </div>

          <div className="z-col-6">
            <ChartCard title="Night Contribution Margin / Order by City" subtitle="Q7: Includes ₹5,15,200/city store-night fixed cost (4 stores × 56 nights × ₹2,300)">
              <div className="z-chart-box">
                <ResponsiveContainer width="100%" height="100%">
                  <BarChart data={sortedByNightMargin}>
                    <CartesianGrid strokeDasharray="3 3" />
                    <XAxis dataKey="city" />
                    <YAxis tickFormatter={v => `₹${v}`} />
                    <Tooltip formatter={v => fmtInr(v, 2)} />
                    <ReferenceLine y={0} stroke="var(--chart-axis)" />
                    <Bar dataKey="nightMarginPerOrder" name="Night CM / Order" radius={[4, 4, 0, 0]} animationDuration={650}>
                      {sortedByNightMargin.map(c => (
                        <Cell key={c.city} fill={Number(c.nightMarginPerOrder) < 0 ? 'var(--color-danger)' : 'var(--color-success)'} />
                      ))}
                    </Bar>
                  </BarChart>
                </ResponsiveContainer>
              </div>
            </ChartCard>
          </div>
        </div>
      </RevealSection>

      <RevealSection delay={0.05}>
        <ChartCard title="City Performance Comparison & Rankings" subtitle="Sortable columns — click any city row to toggle the global city filter">
          <DataTable
            rowKey="city"
            rows={cities}
            initialSort={{ key: 'netGmv', dir: 'desc' }}
            onRowClick={c => updateFilter('city', filters.city === c.city ? 'ALL' : c.city)}
            isRowSelected={c => filters.city === c.city}
            columns={[
              { key: 'rank', label: 'Rank', render: c => <span className="font-semibold" style={{ color: 'var(--text-secondary)' }}>#{c.rank}</span> },
              { key: 'city', label: 'City', cellClass: 'font-semibold' },
              { key: 'orders', label: 'Orders', align: 'right', render: c => fmtNumber(c.orders) },
              { key: 'nightOrderSharePct', label: 'Night Share', align: 'right', render: c => fmtPct(c.nightOrderSharePct) },
              { key: 'grossGmv', label: 'Gross GMV', align: 'right', render: c => fmtInrCompact(c.grossGmv) },
              { key: 'netGmv', label: 'Net GMV', align: 'right', cellClass: 'font-medium', render: c => fmtInr(c.netGmv) },
              { key: 'netRevenue', label: 'Net Revenue', align: 'right', cellClass: 'font-medium', render: c => fmtInr(c.netRevenue) },
              {
                key: 'contributionMargin',
                label: 'Total CM',
                align: 'right',
                cellClass: 'font-semibold',
                style: c => ({ color: Number(c.contributionMargin) >= 0 ? 'var(--color-success)' : 'var(--color-danger)' }),
                render: c => fmtInr(c.contributionMargin),
              },
              {
                key: 'nightMarginPerOrder',
                label: 'Night CM/Ord',
                align: 'right',
                cellClass: 'font-bold',
                style: c => ({ color: Number(c.nightMarginPerOrder) >= 0 ? 'var(--color-success)' : 'var(--color-danger)' }),
                render: c => fmtInr(c.nightMarginPerOrder, 2),
              },
              { key: 'onTimePct', label: 'On-Time %', align: 'right', render: c => fmtPct(c.onTimePct) },
              { key: 'refundRatePct', label: 'Refund %', align: 'right', style: () => ({ color: 'var(--color-warning)' }), render: c => fmtPct(c.refundRatePct) },
              { key: 'repeatRatePct', label: 'Repeat %', align: 'right', render: c => fmtPct(c.repeatRatePct) },
            ]}
          />
        </ChartCard>
      </RevealSection>

      <RevealSection delay={0.08}>
        <ChartCard title={`Store-Level Drill-Down (${stores.length} Stores)`} subtitle="Searchable, sortable, and paginated store unit economics">
          <DataTable
            rowKey="storeId"
            rows={stores}
            searchable
            searchPlaceholder="Filter stores by ID or city..."
            pageSize={10}
            columns={[
              { key: 'storeId', label: 'Store', cellClass: 'z-mono font-semibold' },
              { key: 'city', label: 'City' },
              {
                key: 'nightEnabled',
                label: 'Type',
                render: s => Number(s.nightEnabled) === 1
                  ? <span className="z-badge z-badge-info">Night</span>
                  : <span className="z-badge z-badge-neutral">Day Only</span>,
              },
              { key: 'orders', label: 'Orders', align: 'right', render: s => fmtNumber(s.orders) },
              { key: 'nightOrders', label: 'Night Orders', align: 'right', render: s => fmtNumber(s.nightOrders) },
              { key: 'storeNightCost', label: 'Store-Night Cost', align: 'right', render: s => fmtInr(s.storeNightCost) },
              {
                key: 'nightContributionMargin',
                label: 'Night CM',
                align: 'right',
                cellClass: 'font-medium',
                style: s => ({ color: Number(s.nightContributionMargin) < 0 ? 'var(--color-danger)' : 'var(--color-success)' }),
                render: s => Number(s.nightEnabled) === 1 ? fmtInr(s.nightContributionMargin) : '—',
              },
              {
                key: 'nightMarginPerOrder',
                label: 'Night CM / Ord',
                align: 'right',
                cellClass: 'font-semibold',
                style: s => ({ color: Number(s.nightMarginPerOrder) < 0 ? 'var(--color-danger)' : 'var(--color-success)' }),
                render: s => Number(s.nightEnabled) === 1 ? fmtInr(s.nightMarginPerOrder, 2) : '—',
              },
              { key: 'contributionMargin', label: 'Total CM', align: 'right', cellClass: 'font-semibold', render: s => fmtInr(s.contributionMargin) },
            ]}
          />
        </ChartCard>
      </RevealSection>
    </div>
  )
}
