import React, { useEffect, useState } from 'react'
import {
  ResponsiveContainer, BarChart, Bar, ComposedChart, Line, XAxis, YAxis, CartesianGrid, Tooltip, Legend, Cell
} from 'recharts'
import { Users, Repeat, Moon, ShoppingBag } from 'lucide-react'
import { zipptoApi, isAbortError } from '../services/api'
import { useFilters } from '../context/FilterContext'
import { KpiCard, ChartCard, LoadingState, ErrorState, EmptyState, PageHeader, SectionSkeleton } from '../components/UiPrimitives'
import { StaggerGrid, StaggerItem, RevealSection } from '../components/MotionPrimitives'
import { DataTable } from '../components/DataTable'
import { fmtNumber, fmtInr, fmtPct } from '../utils/format'

export default function CustomerAnalyticsPage() {
  const { filters, resetFilters } = useFilters()
  const [repeat, setRepeat] = useState(null)
  const [nightRep, setNightRep] = useState(null)
  const [behavior, setBehavior] = useState(null)
  const [loading, setLoading] = useState(true)
  const [behaviorLoading, setBehaviorLoading] = useState(true)
  const [error, setError] = useState(null)
  const [lastUpdated, setLastUpdated] = useState(null)

  const load = (signal) => {
    if (!repeat) setLoading(true)
    setBehaviorLoading(true)
    setError(null)

    // Priority 1: Core repeat KPIs paint without blocking on heavy 6-query cohort behavior endpoint
    const pCore = Promise.all([
      zipptoApi.getRepeatRate(filters, signal),
      zipptoApi.getNightRepeatRate(filters, signal),
    ]).then(([r, nr]) => {
      if (signal?.aborted) return
      setRepeat(r); setNightRep(nr)
      setLoading(false)
      setLastUpdated(new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', second: '2-digit' }))
    }).catch(e => {
      if (!isAbortError(e)) { setError(e?.response?.data?.message || e.message); setLoading(false) }
    })

    // Priority 2: Segments, trends, and weekly retention cohort matrix
    const pBeh = zipptoApi.getCustomerBehavior(filters, signal)
      .then(b => { if (!signal?.aborted) setBehavior(b) })
      .catch(() => {})
      .finally(() => { if (!signal?.aborted) setBehaviorLoading(false) })

    return Promise.allSettled([pCore, pBeh])
  }

  useEffect(() => {
    const controller = new AbortController()
    load(controller.signal)
    return () => controller.abort()
  }, [JSON.stringify(filters)])

  if (loading && !repeat) return <LoadingState label="Loading customer repeat KPIs..." />
  if (error && !repeat) return <ErrorState message={error} onRetry={() => load()} />
  if (!repeat || Number(repeat.activeCustomers) === 0) {
    return <EmptyState title="No customer records match the selected filters" onAction={resetFilters} />
  }

  const ov = behavior?.overlap || {}
  const cohorts = behavior?.weeklyNightCohorts || []
  const cohortWeeks = [...new Set(cohorts.map(c => c.cohortWeek))].sort((a, b) => a - b)

  return (
    <div className="z-page-stack">
      <PageHeader
        title="Customer Analytics & Retention Cohorts"
        subtitle="Customer base coverage, repeat purchase behavior, night-day cross-shopping, frequency, and city-level customer performance"
        badge={behaviorLoading ? <span className="z-badge z-badge-info">Updating…</span> : (lastUpdated ? <span className="z-badge z-badge-neutral">Synced {lastUpdated}</span> : null)}
      />

      <StaggerGrid>
        <StaggerItem>
          <KpiCard
            title="Total Registered Customers"
            value={fmtNumber(repeat.totalCustomers)}
            rawValue={repeat.totalCustomers}
            formatter={v => fmtNumber(Math.round(v))}
            subtitle={`${fmtNumber(repeat.activeCustomers)} active buyers in window`}
            tooltip="Total registered customers in customers.csv for the selected city."
            icon={Users}
          />
        </StaggerItem>
        <StaggerItem>
          <KpiCard
            title="Repeat Customers"
            value={fmtNumber(repeat.repeatCustomers)}
            rawValue={repeat.repeatCustomers}
            formatter={v => fmtNumber(Math.round(v))}
            badge={fmtPct(repeat.repeatRatePct)}
            badgeTone="positive"
            subtitle={`Avg ${repeat.avgOrdersPerActiveCustomer} orders / active buyer`}
            tooltip="Customers who placed 2 or more delivered orders within the selected window."
            icon={Repeat}
          />
        </StaggerItem>
        <StaggerItem>
          <KpiCard
            title="Night Repeat Rate (Q8)"
            value={fmtPct(nightRep?.nightRepeatRatePct)}
            rawValue={nightRep?.nightRepeatRatePct}
            formatter={v => fmtPct(v)}
            badgeTone="info"
            badge="≥2 Night Orders"
            subtitle={`${fmtNumber(nightRep?.repeatNightCustomers)} / ${fmtNumber(nightRep?.nightCustomers)} night buyers`}
            tooltip="Percentage of post-launch night buyers who placed 2 or more night orders."
            icon={Moon}
          />
        </StaggerItem>
        <StaggerItem>
          <KpiCard
            title="Night & Day Overlap"
            value={fmtPct(ov.pctNightBuyersAlsoOrderingDay)}
            rawValue={ov.pctNightBuyersAlsoOrderingDay}
            formatter={v => fmtPct(v)}
            badgeTone="cyan"
            badge={`${fmtNumber(ov.bothNightAndDayCustomers)} Cross-Shoppers`}
            subtitle={`${fmtNumber(ov.nightOnlyCustomers)} night-only · ${fmtNumber(ov.dayOnlyCustomers)} day-only`}
            tooltip="Share of post-launch night buyers who also placed daytime orders."
            icon={ShoppingBag}
          />
        </StaggerItem>
      </StaggerGrid>

      <RevealSection>
        <div className="z-grid-12">
          <div className="z-col-6">
            <ChartCard title="Night Order Frequency Distribution" subtitle="Post-launch night buyers grouped by order count">
              <div className="z-chart-box-sm">
                {behaviorLoading && !behavior ? (
                  <SectionSkeleton height="100%" />
                ) : (
                <ResponsiveContainer width="100%" height="100%">
                  <BarChart data={behavior?.nightFrequencyDistribution || []}>
                    <CartesianGrid strokeDasharray="3 3" />
                    <XAxis dataKey="frequencyBucket" />
                    <YAxis />
                    <Tooltip formatter={v => fmtNumber(v)} />
                    <Bar dataKey="customers" name="Customers" fill="var(--chart-primary)" radius={[4, 4, 0, 0]} animationDuration={600} />
                  </BarChart>
                </ResponsiveContainer>
                )}
              </div>
            </ChartCard>
          </div>

          <div className="z-col-6">
            <ChartCard title="Weekly Active vs Night Customer Trends" subtitle="Distinct active buyers & orders per active buyer across weeks">
              <div className="z-chart-box-sm">
                {behaviorLoading && !behavior ? (
                  <SectionSkeleton height="100%" />
                ) : (
                <ResponsiveContainer width="100%" height="100%">
                  <ComposedChart data={behavior?.weeklyCustomerTrends || []}>
                    <CartesianGrid strokeDasharray="3 3" />
                    <XAxis dataKey="weekNumber" tickFormatter={w => `W${w}`} />
                    <YAxis yAxisId="left" />
                    <YAxis yAxisId="right" orientation="right" />
                    <Tooltip />
                    <Legend />
                    <Bar yAxisId="left" dataKey="activeCustomers" name="Active Buyers" fill="var(--chart-muted)" radius={[3, 3, 0, 0]} />
                    <Bar yAxisId="left" dataKey="nightCustomers" name="Night Buyers" fill="var(--chart-primary)" radius={[3, 3, 0, 0]} />
                    <Line yAxisId="right" type="monotone" dataKey="ordersPerActiveCustomer" name="Orders / Buyer" stroke="var(--chart-secondary)" strokeWidth={2} />
                  </ComposedChart>
                </ResponsiveContainer>
                )}
              </div>
            </ChartCard>
          </div>
        </div>
      </RevealSection>

      <RevealSection delay={0.05}>
        <ChartCard title="City-Level Customer Performance" subtitle="Sortable metrics across registered base, active buyers, overall repeat %, and night repeat %">
          <DataTable
            rowKey="city"
            rows={behavior?.cityCustomerPerformance || []}
            columns={[
              { key: 'city', label: 'City', cellClass: 'font-semibold' },
              { key: 'registeredCustomers', label: 'Registered', align: 'right', render: c => fmtNumber(c.registeredCustomers) },
              { key: 'activeCustomers', label: 'Active Buyers', align: 'right', render: c => fmtNumber(c.activeCustomers) },
              { key: 'repeatCustomers', label: 'Repeat Buyers', align: 'right', render: c => fmtNumber(c.repeatCustomers) },
              { key: 'repeatRatePct', label: 'Repeat Rate', align: 'right', cellClass: 'font-medium', render: c => fmtPct(c.repeatRatePct) },
              { key: 'nightCustomers', label: 'Night Buyers', align: 'right', render: c => fmtNumber(c.nightCustomers) },
              { key: 'nightRepeatRatePct', label: 'Night Repeat Rate', align: 'right', cellClass: 'font-semibold', style: () => ({ color: 'var(--accent-primary)' }), render: c => fmtPct(c.nightRepeatRatePct) },
              { key: 'avgOrdersPerCustomer', label: 'Avg Orders / Buyer', align: 'right' },
              { key: 'avgCustomerGmv', label: 'Avg GMV / Buyer', align: 'right', cellClass: 'font-medium', render: c => fmtInr(c.avgCustomerGmv, 2) },
            ]}
          />
        </ChartCard>
      </RevealSection>

      <RevealSection delay={0.07}>
        <div className="z-grid-12">
          <div className="z-col-6">
            <ChartCard title="Customer Segment Behavior" subtitle="Pre-launch vs post-launch activity across Night/Day buyer segments">
              <DataTable
                rowKey="customerSegment"
                rows={behavior?.segmentBehavior || []}
                columns={[
                  { key: 'customerSegment', label: 'Segment', cellClass: 'font-semibold' },
                  { key: 'customers', label: 'Customers', align: 'right', render: s => fmtNumber(s.customers) },
                  { key: 'avgPreLaunchOrders', label: 'Pre Ord', align: 'right' },
                  { key: 'avgPostLaunchDayOrders', label: 'Post Day', align: 'right' },
                  { key: 'avgPostLaunchNightOrders', label: 'Post Night', align: 'right' },
                  { key: 'varMarginPerUser', label: 'Var CM / User', align: 'right', cellClass: 'font-semibold', render: s => fmtInr(s.varMarginPerUser, 2) },
                  { key: 'totalVarMargin', label: 'Total Var CM', align: 'right', cellClass: 'font-semibold', render: s => fmtInr(s.totalVarMargin) },
                ]}
              />
            </ChartCard>
          </div>

          <div className="z-col-6">
            <ChartCard title="Night Repeat Rate by City" subtitle="% of night buyers placing ≥2 night orders">
              <div className="z-chart-box-sm">
                <ResponsiveContainer width="100%" height="100%">
                  <BarChart data={nightRep?.byCity || []}>
                    <CartesianGrid strokeDasharray="3 3" />
                    <XAxis dataKey="city" />
                    <YAxis tickFormatter={v => `${v}%`} />
                    <Tooltip formatter={v => fmtPct(v)} />
                    <Bar dataKey="nightRepeatRatePct" name="Night Repeat %" radius={[4, 4, 0, 0]} animationDuration={600}>
                      {(nightRep?.byCity || []).map((c, i) => (
                        <Cell key={c.city} fill={['var(--chart-primary)', 'var(--chart-secondary)', 'var(--color-success)', 'var(--color-warning)'][i % 4]} />
                      ))}
                    </Bar>
                  </BarChart>
                </ResponsiveContainer>
              </div>
            </ChartCard>
          </div>
        </div>
      </RevealSection>

      <RevealSection delay={0.09}>
        <ChartCard title="Weekly Night Cohort Retention Matrix (%)" subtitle="Rows = week of customer's first night order; Columns = weeks since first night order">
          <div className="z-table-wrap">
            <table className="z-table" style={{ textAlign: 'center' }}>
              <thead>
                <tr>
                  <th style={{ textAlign: 'left' }}>Cohort</th>
                  <th className="z-num">Users</th>
                  {[0, 1, 2, 3, 4, 5, 6, 7].map(k => <th key={k} style={{ textAlign: 'center' }}>W+{k}</th>)}
                </tr>
              </thead>
              <tbody>
                {cohortWeeks.map(cw => {
                  const rowData = cohorts.filter(c => c.cohortWeek === cw)
                  const size = rowData[0]?.cohortUsers || 0
                  return (
                    <tr key={cw}>
                      <td style={{ textAlign: 'left' }} className="font-semibold">Week {cw}</td>
                      <td className="z-num" style={{ color: 'var(--text-secondary)' }}>{fmtNumber(size)}</td>
                      {[0, 1, 2, 3, 4, 5, 6, 7].map(k => {
                        const cell = rowData.find(c => Number(c.weeksSinceFirst) === k)
                        if (!cell) return <td key={k} style={{ color: 'var(--text-muted)' }}>—</td>
                        const pct = Number(cell.retentionPct)
                        const style = k === 0
                          ? { backgroundColor: 'var(--accent-primary)', color: '#FFFFFF', fontWeight: 600 }
                          : pct >= 25
                          ? { backgroundColor: 'var(--accent-primary-soft)', color: 'var(--accent-primary)', fontWeight: 600 }
                          : { backgroundColor: 'var(--bg-primary)', color: 'var(--text-primary)' }
                        return <td key={k} style={style}>{pct.toFixed(1)}%</td>
                      })}
                    </tr>
                  )
                })}
              </tbody>
            </table>
          </div>
        </ChartCard>
      </RevealSection>
    </div>
  )
}
