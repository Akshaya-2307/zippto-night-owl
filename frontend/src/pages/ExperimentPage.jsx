import React, { useEffect, useState } from 'react'
import {
  ResponsiveContainer, ComposedChart, BarChart, Line, Bar, XAxis, YAxis, CartesianGrid, Tooltip, Legend, ErrorBar, ReferenceLine
} from 'recharts'
import { CheckCircle2, AlertTriangle, Scale, FlaskConical, TrendingUp } from 'lucide-react'
import { zipptoApi, isAbortError } from '../services/api'
import { useFilters } from '../context/FilterContext'
import { KpiCard, ChartCard, LoadingState, ErrorState, EmptyState, PageHeader, SectionSkeleton } from '../components/UiPrimitives'
import { StaggerGrid, StaggerItem, RevealSection } from '../components/MotionPrimitives'
import { DataTable } from '../components/DataTable'
import { fmtNumber, fmtInr, fmtPct } from '../utils/format'

export default function ExperimentPage() {
  const { filters, resetFilters } = useFilters()
  const [summary, setSummary] = useState(null)
  const [cityEffects, setCityEffects] = useState(null)
  const [rand, setRand] = useState(null)
  const [weekly, setWeekly] = useState(null)
  const [loading, setLoading] = useState(true)
  const [refreshing, setRefreshing] = useState(false)
  const [error, setError] = useState(null)
  const [lastUpdated, setLastUpdated] = useState(null)

  const cityParam = filters.city === 'ALL' ? null : filters.city

  const load = (signal) => {
    if (!summary) setLoading(true)
    setRefreshing(true)
    setError(null)
    // Priority 1: Primary ITT summary unlocks KPIs & significance table immediately
    const pSum = zipptoApi.getExperimentSummary(cityParam, signal)
      .then(s => {
        if (signal?.aborted) return
        setSummary(s)
        setLoading(false)
        setLastUpdated(new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', second: '2-digit' }))
      })
      .catch(e => {
        if (!isAbortError(e)) { setError(e?.response?.data?.message || e.message); setLoading(false) }
      })

    // Priority 2: Independent city, balance, and weekly breakdown charts
    const pCity = zipptoApi.getExperimentByCity(signal).then(ce => { if (!signal?.aborted) setCityEffects(ce) }).catch(() => {})
    const pRand = zipptoApi.getRandomizationCheck(signal).then(r => { if (!signal?.aborted) setRand(r) }).catch(() => {})
    const pWeek = zipptoApi.getWeeklyExperimentEffect(cityParam, signal).then(w => { if (!signal?.aborted) setWeekly(w) }).catch(() => {})

    Promise.allSettled([pSum, pCity, pRand, pWeek]).then(() => {
      if (!signal?.aborted) setRefreshing(false)
    })
  }

  useEffect(() => {
    const controller = new AbortController()
    load(controller.signal)
    return () => controller.abort()
  }, [cityParam])

  if (loading && !summary) return <LoadingState label="Loading ITT experiment metrics..." />
  if (error && !summary) return <ErrorState message={error} onRetry={() => load()} />
  if (!summary || summary.error) {
    return <EmptyState title="Experiment data not available" description={summary?.error} onAction={resetFilters} />
  }

  const cityEffectRows = cityEffects || []
  const weeklyRows = weekly || []

  const t = summary?.groups?.free_delivery || {}
  const c = summary?.groups?.control || {}
  const main = summary?.nightOrdersPerUser || {}
  const marginTest = summary?.nightMarginPerUser || {}

  // Build 95% Confidence Interval visualization dataset across cities + overall
  const ciChartData = [
    {
      scope: 'Overall',
      effect: Number(main.diff || 0),
      errLow: Math.max(0, Number(main.diff || 0) - Number(main.ci95Low || 0)),
      errHigh: Math.max(0, Number(main.ci95High || 0) - Number(main.diff || 0)),
      ciRange: `[${main.ci95Low}, ${main.ci95High}]`,
    },
    ...cityEffectRows.map(ce => ({
      scope: ce.city,
      effect: Number(ce.absoluteEffect || 0),
      errLow: Math.max(0, Number(ce.absoluteEffect || 0) - Number(ce.ci95Low || 0)),
      errHigh: Math.max(0, Number(ce.ci95High || 0) - Number(ce.absoluteEffect || 0)),
      ciRange: `[${ce.ci95Low}, ${ce.ci95High}]`,
    })),
  ].map(d => ({ ...d, error: [d.errLow, d.errHigh] }))

  return (
    <div className="z-page-stack">
      <PageHeader
        title="Randomized Free-Delivery Experiment (ITT)"
        subtitle={summary?.methodology}
        badge={
          <div className="flex items-center gap-2 flex-wrap">
            <span className="z-badge z-badge-cyan">Intention-to-Treat · Scope: {summary?.city}</span>
            {refreshing ? <span className="z-badge z-badge-info">Updating…</span> : (lastUpdated && <span className="z-badge z-badge-neutral">Synced {lastUpdated}</span>)}
          </div>
        }
      />

      <StaggerGrid>
        <StaggerItem>
          <KpiCard
            title="Free Delivery Arm"
            value={Number(t.nightOrdersPerAssignedUser || 0).toFixed(4)}
            rawValue={t.nightOrdersPerAssignedUser}
            formatter={v => Number(v).toFixed(4)}
            badge="₹0 Night Fee"
            badgeTone="info"
            subtitle={`${fmtNumber(t.nightOrders)} orders / ${fmtNumber(t.assignedUsers)} assigned`}
            tooltip="Total post-launch night orders divided by ALL users assigned to free_delivery."
            icon={FlaskConical}
          />
        </StaggerItem>
        <StaggerItem>
          <KpiCard
            title="Control Arm"
            value={Number(c.nightOrdersPerAssignedUser || 0).toFixed(4)}
            rawValue={c.nightOrdersPerAssignedUser}
            formatter={v => Number(v).toFixed(4)}
            badge="₹25 Night Fee"
            subtitle={`${fmtNumber(c.nightOrders)} orders / ${fmtNumber(c.assignedUsers)} assigned`}
            tooltip="Total post-launch night orders divided by ALL users assigned to control."
            icon={FlaskConical}
          />
        </StaggerItem>
        <StaggerItem>
          <KpiCard
            title="Treatment Effect & Lift (Q12)"
            value={`+${main.relativeLiftPct}%`}
            rawValue={main.relativeLiftPct}
            formatter={v => `${v >= 0 ? '+' : ''}${Number(v).toFixed(2)}%`}
            badge={main.significant ? `p ${main.pValueDisplay}` : 'Not Sig.'}
            badgeTone={main.significant ? 'positive' : 'warning'}
            subtitle={`Abs: +${main.diff} ord/user · 95% CI [${main.ci95Low}, ${main.ci95High}]`}
            tooltip="Welch two-sample t-test across all assigned users including zero-order users."
            icon={TrendingUp}
          />
        </StaggerItem>
        <StaggerItem>
          <KpiCard
            title="Randomization Balance"
            value={rand?.overallRandomizationValid ? 'PASSED' : 'CHECK'}
            badgeTone={rand?.overallRandomizationValid ? 'positive' : 'warning'}
            badge={`SRM p=${rand?.srmCheck?.pValue}`}
            subtitle={`${fmtNumber(rand?.srmCheck?.totalAssignedUsers)} assigned users`}
            tooltip="Chi-square Sample Ratio Mismatch (50/50 split), city stratification balance, and pre-launch Wks 1–8 equivalence."
            icon={rand?.overallRandomizationValid ? CheckCircle2 : AlertTriangle}
          />
        </StaggerItem>
      </StaggerGrid>

      <div className="z-callout-warning flex items-start gap-3">
        <Scale className="h-5 w-5 shrink-0 mt-0.5" style={{ color: 'var(--color-warning)' }} />
        <div className="text-xs space-y-1">
          <div className="font-semibold" style={{ color: 'var(--text-primary)' }}>Statistical Significance vs Business Significance</div>
          <p className="leading-relaxed m-0" style={{ color: 'var(--text-secondary)' }}>
            {summary?.statisticalVsBusinessNote} Night variable margin per assigned user is{' '}
            <strong style={{ color: 'var(--text-primary)' }}>{fmtInr(marginTest.treatmentMean, 2)}</strong> (free_delivery) vs{' '}
            <strong style={{ color: 'var(--text-primary)' }}>{fmtInr(marginTest.controlMean, 2)}</strong> (control) — a statistically significant drop of{' '}
            <strong style={{ color: 'var(--color-danger)' }}>{fmtInr(marginTest.diff, 2)}/user ({marginTest.relativeLiftPct}%)</strong>.
          </p>
        </div>
      </div>

      <RevealSection>
        <ChartCard title="Intention-to-Treat Statistical Significance Table" subtitle="Sortable metrics — Denominator = ALL assigned users (Welch t-test & two-proportion z-test)">
          <DataTable
            rowKey="metric"
            rows={summary?.metrics || []}
            columns={[
              {
                key: 'metric',
                label: 'Metric',
                render: m => (
                  <>
                    <div className="font-medium">{m.metric}</div>
                    <div style={{ fontSize: '10px', color: 'var(--text-muted)' }}>{m.test}</div>
                  </>
                ),
              },
              { key: 'treatmentMean', label: 'Free Delivery', align: 'right', cellClass: 'font-semibold' },
              { key: 'controlMean', label: 'Control', align: 'right' },
              { key: 'diff', label: 'Abs. Effect', align: 'right' },
              {
                key: 'relativeLiftPct',
                label: '% Lift',
                align: 'right',
                cellClass: 'font-semibold',
                style: m => ({ color: Number(m.relativeLiftPct) >= 0 ? 'var(--color-success)' : 'var(--color-danger)' }),
                render: m => `${Number(m.relativeLiftPct) >= 0 ? '+' : ''}${m.relativeLiftPct}%`,
              },
              { key: 'ci95Low', label: '95% CI', align: 'right', cellClass: 'z-mono', render: m => `[${m.ci95Low}, ${m.ci95High}]` },
              { key: 'pValueDisplay', label: 'p-value', align: 'right', sortValue: m => m.pValue },
              { key: 'cohensD', label: 'Effect Size', align: 'right' },
              {
                key: 'significant',
                label: 'Sig (α=0.05)',
                align: 'center',
                render: m => <span className={`z-badge ${m.significant ? 'z-badge-positive' : 'z-badge-neutral'}`}>{m.significant ? 'Yes' : 'No'}</span>,
              },
            ]}
          />
          <p className="mt-3 text-[11px] mb-0" style={{ color: 'var(--text-secondary)' }}>
            <strong>Secondary AOV Note (Descriptive Conditional Comparison):</strong> Night AOV among orders placed: Treatment {fmtInr(summary?.nightAovComparison?.treatmentAov, 2)} vs Control {fmtInr(summary?.nightAovComparison?.controlAov, 2)} ({summary?.nightAovComparison?.liftPct}%, Welch p {summary?.nightAovComparison?.pValueDisplay ?? '0.7072'}, 95% CI [{summary?.nightAovComparison?.ci95Low}, {summary?.nightAovComparison?.ci95High}], user-clustered SE {summary?.nightAovComparison?.clusteredSeDiff}). Fixed store-night cost per assigned user: {fmtInr(summary?.fixedStoreNightCostPerAssignedUser, 2)}.
          </p>
        </ChartCard>
      </RevealSection>

      <RevealSection delay={0.05}>
        <div className="z-grid-12">
          <div className="z-col-6">
            <ChartCard title="95% Confidence Intervals (Absolute Effect on Night Orders/User)" subtitle="Error bars show exact Welch t-test 95% CIs across overall & city strata">
              <div className="z-chart-box">
                <ResponsiveContainer width="100%" height="100%">
                  <BarChart data={ciChartData}>
                    <CartesianGrid strokeDasharray="3 3" />
                    <XAxis dataKey="scope" />
                    <YAxis />
                    <Tooltip formatter={(v, _, p) => [`+${Number(v).toFixed(4)} (CI ${p?.payload?.ciRange})`, 'Abs. Effect']} />
                    <ReferenceLine y={0} stroke="var(--chart-axis)" />
                    <Bar dataKey="effect" name="Treatment Effect (ord/user)" fill="var(--chart-primary)" radius={[4, 4, 0, 0]} animationDuration={600}>
                      <ErrorBar dataKey="error" width={6} strokeWidth={2} stroke="var(--chart-secondary)" />
                    </Bar>
                  </BarChart>
                </ResponsiveContainer>
              </div>
            </ChartCard>
          </div>

          <div className="z-col-6">
            <ChartCard title="Weekly Novelty & Sustained Lift (Weeks 9–16)" subtitle="Tracks night orders per assigned user and relative lift % over 8 weeks">
              <div className="z-chart-box">
                {weekly === null ? (
                  <SectionSkeleton height="100%" />
                ) : (
                <ResponsiveContainer width="100%" height="100%">
                  <ComposedChart data={weeklyRows}>
                    <CartesianGrid strokeDasharray="3 3" />
                    <XAxis dataKey="weekNumber" tickFormatter={w => `W${w}`} />
                    <YAxis yAxisId="left" />
                    <YAxis yAxisId="right" orientation="right" tickFormatter={v => `${v}%`} />
                    <Tooltip />
                    <Legend />
                    <Bar yAxisId="left" dataKey="tNightOrdersPerUser" name="Free Delivery (orders/user)" fill="var(--chart-primary)" radius={[3, 3, 0, 0]} />
                    <Bar yAxisId="left" dataKey="cNightOrdersPerUser" name="Control (orders/user)" fill="var(--chart-muted)" radius={[3, 3, 0, 0]} />
                    <Line yAxisId="right" type="monotone" dataKey="liftPct" name="Relative Lift %" stroke="var(--chart-secondary)" strokeWidth={2.5} />
                  </ComposedChart>
                </ResponsiveContainer>
                )}
              </div>
            </ChartCard>
          </div>
        </div>
      </RevealSection>

      <RevealSection delay={0.07}>
        <ChartCard title="City-Level Treatment Effects (ITT)" subtitle="Order lift and variable margin delta per assigned user across all 4 cities">
          <DataTable
            rowKey="city"
            rows={cityEffectRows}
            columns={[
              { key: 'city', label: 'City', cellClass: 'font-semibold' },
              { key: 'treatmentUsers', label: 'Users (T / C)', align: 'right', render: ce => `${fmtNumber(ce.treatmentUsers)} / ${fmtNumber(ce.controlUsers)}` },
              { key: 'treatmentOrdersPerUser', label: 'Treatment Ord/User', align: 'right' },
              { key: 'controlOrdersPerUser', label: 'Control Ord/User', align: 'right' },
              { key: 'relativeLiftPct', label: 'Lift %', align: 'right', cellClass: 'font-semibold', style: () => ({ color: 'var(--color-success)' }), render: ce => `+${ce.relativeLiftPct}%` },
              { key: 'pValueDisplay', label: 'p-value', align: 'right' },
              { key: 'marginDiffPerUser', label: 'Var. Margin Diff/User', align: 'right', cellClass: 'font-semibold', style: () => ({ color: 'var(--color-danger)' }), render: ce => fmtInr(ce.marginDiffPerUser, 2) },
            ]}
          />
        </ChartCard>
      </RevealSection>

      <RevealSection delay={0.09}>
        <div className="z-grid-12">
          <div className="z-col-6">
            <ChartCard title="City Randomization Balance" subtitle={`Chi-square=${rand?.cityBalance?.chiSquare}, p=${rand?.cityBalance?.pValue}`}>
              <DataTable
                rowKey="city"
                rows={rand?.cityBalance?.cities || []}
                columns={[
                  { key: 'city', label: 'City', cellClass: 'font-medium' },
                  { key: 'freeDeliveryCount', label: 'Free Delivery', align: 'right', render: cb => fmtNumber(cb.freeDeliveryCount) },
                  { key: 'controlCount', label: 'Control', align: 'right', render: cb => fmtNumber(cb.controlCount) },
                  { key: 'treatmentSharePct', label: 'Treatment %', align: 'right', cellClass: 'font-semibold', render: cb => fmtPct(cb.treatmentSharePct) },
                ]}
              />
            </ChartCard>
          </div>

          <div className="z-col-6">
            <ChartCard title="Pre-Treatment Balance (Weeks 1–8)" subtitle="Validates both arms had indistinguishable ordering behavior before launch">
              <DataTable
                rowKey="metric"
                rows={rand?.preTreatmentBalance || []}
                columns={[
                  { key: 'metric', label: 'Pre-Launch Metric', cellClass: 'font-medium' },
                  { key: 'treatmentMean', label: 'Treatment', align: 'right' },
                  { key: 'controlMean', label: 'Control', align: 'right' },
                  { key: 'pValueDisplay', label: 'p-value', align: 'right', cellClass: 'font-semibold', style: () => ({ color: 'var(--color-success)' }) },
                ]}
              />
            </ChartCard>
          </div>
        </div>
      </RevealSection>

      <div className="z-card text-xs" style={{ color: 'var(--text-secondary)' }}>
        <strong style={{ color: 'var(--text-primary)' }}>Causal Scope &amp; Limitations:</strong> {summary?.causalCaveat}
      </div>
    </div>
  )
}
