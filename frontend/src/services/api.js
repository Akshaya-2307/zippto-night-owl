import axios from 'axios'

const api = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL || '/api',
  timeout: 120000,
})

function cleanParams(params = {}) {
  const out = {}
  Object.entries(params).forEach(([k, v]) => {
    if (v !== undefined && v !== null && v !== '' && v !== 'ALL') {
      out[k] = v
    }
  })
  return out
}

export const zipptoApi = {
  // Health & Filters
  getHealth: () => api.get('/health').then(r => r.data),
  getFilters: () => api.get('/dashboard/filters').then(r => r.data),

  // Dashboard Overview
  getOverview: (f) => api.get('/dashboard/overview', { params: cleanParams(f) }).then(r => r.data),
  getCityPerformance: (f) => api.get('/dashboard/city-performance', { params: cleanParams(f) }).then(r => r.data),
  getHourlyPerformance: (f) => api.get('/dashboard/hourly-performance', { params: cleanParams(f) }).then(r => r.data),
  getWeeklyPerformance: (f) => api.get('/dashboard/weekly-performance', { params: cleanParams(f) }).then(r => r.data),
  getBusinessQuestions: () => api.get('/dashboard/business-questions').then(r => r.data),

  // Orders & Night vs Day
  getOrders: (f) => api.get('/orders', { params: cleanParams(f) }).then(r => r.data),
  getOrdersSummary: () => api.get('/orders/summary').then(r => r.data),
  getNightVsDay: (f) => api.get('/orders/night-vs-day', { params: cleanParams(f) }).then(r => r.data),

  // Revenue & Unit Economics
  getGmv: (f) => api.get('/analytics/gmv', { params: cleanParams(f) }).then(r => r.data),
  getAov: (f) => api.get('/analytics/aov', { params: cleanParams(f) }).then(r => r.data),
  getRefunds: (f) => api.get('/analytics/refunds', { params: cleanParams(f) }).then(r => r.data),
  getContributionMargin: (f) => api.get('/analytics/contribution-margin', { params: cleanParams(f) }).then(r => r.data),
  getMarginByCity: (f) => api.get('/analytics/margin-by-city', { params: cleanParams(f) }).then(r => r.data),
  getMarginByHour: (f) => api.get('/analytics/margin-by-hour', { params: cleanParams(f) }).then(r => r.data),
  getMarginByStore: (f) => api.get('/analytics/margin-by-store', { params: cleanParams(f) }).then(r => r.data),
  runWhatIf: (payload) => api.post('/analytics/what-if', payload).then(r => r.data),

  // Customers & Delivery
  getRepeatRate: (f) => api.get('/customers/repeat-rate', { params: cleanParams(f) }).then(r => r.data),
  getNightRepeatRate: (f) => api.get('/customers/night-repeat-rate', { params: cleanParams(f) }).then(r => r.data),
  getCustomerBehavior: (f) => api.get('/customers/behavior', { params: cleanParams(f) }).then(r => r.data),
  getOnTimePerformance: (f) => api.get('/delivery/on-time-performance', { params: cleanParams(f) }).then(r => r.data),

  // Experiment
  getExperimentSummary: (city) => api.get('/experiment/summary', { params: cleanParams({ city }) }).then(r => r.data),
  getExperimentByCity: () => api.get('/experiment/by-city').then(r => r.data),
  getRandomizationCheck: () => api.get('/experiment/randomization-check').then(r => r.data),
  getWeeklyExperimentEffect: (city) => api.get('/experiment/weekly-effect', { params: cleanParams({ city }) }).then(r => r.data),

  // Data Quality & Ingestion
  getDataQualitySummary: () => api.get('/data-quality/summary').then(r => r.data),
  getDataQualityIssues: () => api.get('/data-quality/issues').then(r => r.data),
  getCleaningLog: () => api.get('/data-quality/cleaning-log').then(r => r.data),
  getImportAuthStatus: () => api.get('/data/auth-status').then(r => r.data),
  verifyAdminKey: (adminKey) =>
    api.post('/data/verify-admin-key', null, {
      headers: adminKey ? { 'X-Admin-Key': adminKey } : {},
    }).then(r => r.data),
  getImportStatus: () => api.get('/data/import-status').then(r => r.data),
  getImportHistory: () => api.get('/data/import-history').then(r => r.data),
  getStorageCheck: () => api.get('/data/storage-check').then(r => r.data),
  optimizeStorage: (adminKey) =>
    api.post('/data/optimize-storage', null, {
      params: { confirm: true, backupConfirmed: true },
      timeout: 600000,
      headers: {
        'X-Zippto-Confirm': 'true',
        ...(adminKey ? { 'X-Admin-Key': adminKey } : {}),
      },
    }).then(r => r.data),
  triggerImport: (adminKey) =>
    api.post('/data/import', null, {
      params: { confirm: true },
      timeout: 600000,
      headers: {
        'X-Zippto-Confirm': 'true',
        ...(adminKey ? { 'X-Admin-Key': adminKey } : {}),
      },
    }).then(r => r.data),
  uploadDatasetZip: (file, adminKey) => {
    const form = new FormData()
    form.append('file', file)
    return api.post('/data/upload', form, {
      params: { confirm: true },
      timeout: 600000,
      headers: {
        'X-Zippto-Confirm': 'true',
        ...(adminKey ? { 'X-Admin-Key': adminKey } : {}),
      },
    }).then(r => r.data)
  },

  // Forecast, AI & Reports
  getNightForecast: (city) => api.get('/forecast/night-demand', { params: cleanParams({ city }) }).then(r => r.data),
  askAi: (question) => api.post('/ai/ask', { question }).then(r => r.data),
  getReportsSummary: () => api.get('/reports/summary').then(r => r.data),
  exportReportCsvUrl: (type = 'questions') =>
    `${import.meta.env.VITE_API_BASE_URL || '/api'}/reports/export/csv?type=${encodeURIComponent(type)}`,
}
