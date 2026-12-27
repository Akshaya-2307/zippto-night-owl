import React, { Suspense, lazy } from 'react'
import { Routes, Route, Navigate } from 'react-router-dom'
import AppLayout from './layouts/AppLayout'
import LandingPage from './pages/LandingPage'
import { LoadingState } from './components/UiPrimitives'
import { routeLoaders } from './routes'

const ExecutiveDashboard = lazy(routeLoaders['/dashboard'])
const NightVsDayPage = lazy(routeLoaders['/night-vs-day'])
const CityPerformancePage = lazy(routeLoaders['/cities'])
const UnitEconomicsPage = lazy(routeLoaders['/unit-economics'])
const ExperimentPage = lazy(routeLoaders['/experiment'])
const CustomerAnalyticsPage = lazy(routeLoaders['/customers'])
const DataQualityPage = lazy(routeLoaders['/data-quality'])
const ReportsPage = lazy(routeLoaders['/reports'])
const AiAskPage = lazy(routeLoaders['/ai'])

export default function App() {
  return (
    <Suspense fallback={<LoadingState label="Loading analytics workspace..." />}>
      <Routes>
        <Route element={<AppLayout />}>
          <Route path="/" element={<LandingPage />} />
          <Route path="/dashboard" element={<ExecutiveDashboard />} />
          <Route path="/night-vs-day" element={<NightVsDayPage />} />
          <Route path="/cities" element={<CityPerformancePage />} />
          <Route path="/unit-economics" element={<UnitEconomicsPage />} />
          <Route path="/experiment" element={<ExperimentPage />} />
          <Route path="/customers" element={<CustomerAnalyticsPage />} />
          <Route path="/data-quality" element={<DataQualityPage />} />
          <Route path="/reports" element={<ReportsPage />} />
          <Route path="/ai" element={<AiAskPage />} />
          <Route path="*" element={<Navigate to="/" replace />} />
        </Route>
      </Routes>
    </Suspense>
  )
}
