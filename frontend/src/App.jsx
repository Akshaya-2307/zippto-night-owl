import React from 'react'
import { Routes, Route, Navigate } from 'react-router-dom'
import AppLayout from './layouts/AppLayout'
import LandingPage from './pages/LandingPage'
import ExecutiveDashboard from './pages/ExecutiveDashboard'
import NightVsDayPage from './pages/NightVsDayPage'
import CityPerformancePage from './pages/CityPerformancePage'
import UnitEconomicsPage from './pages/UnitEconomicsPage'
import ExperimentPage from './pages/ExperimentPage'
import CustomerAnalyticsPage from './pages/CustomerAnalyticsPage'
import DataQualityPage from './pages/DataQualityPage'
import ReportsPage from './pages/ReportsPage'
import AiAskPage from './pages/AiAskPage'

export default function App() {
  return (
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
  )
}
