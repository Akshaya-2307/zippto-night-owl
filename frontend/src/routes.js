export const routeLoaders = {
  '/dashboard': () => import('./pages/ExecutiveDashboard'),
  '/night-vs-day': () => import('./pages/NightVsDayPage'),
  '/cities': () => import('./pages/CityPerformancePage'),
  '/unit-economics': () => import('./pages/UnitEconomicsPage'),
  '/experiment': () => import('./pages/ExperimentPage'),
  '/customers': () => import('./pages/CustomerAnalyticsPage'),
  '/data-quality': () => import('./pages/DataQualityPage'),
  '/reports': () => import('./pages/ReportsPage'),
  '/ai': () => import('./pages/AiAskPage'),
}

export function prefetchRoute(path) {
  const loader = routeLoaders[path]
  if (loader) {
    loader().catch(() => {})
  }
}
