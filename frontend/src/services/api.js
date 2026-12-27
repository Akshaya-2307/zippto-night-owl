import axios from 'axios'

const api = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL || '/api',
  timeout: 25000,
})

export function isAbortError(err) {
  return axios.isCancel(err) || err?.name === 'CanceledError' || err?.code === 'ERR_CANCELED'
}

function cleanParams(params = {}) {
  const out = {}
  Object.entries(params).forEach(([k, v]) => {
    if (v !== undefined && v !== null && v !== '' && v !== 'ALL') {
      out[k] = v
    }
  })
  return out
}

const CACHE_TTL_MS = 5 * 60 * 1000
const MAX_CACHE_SIZE = 64
const responseCache = new Map()
const inFlightRequests = new Map()

export function invalidateClientCache() {
  responseCache.clear()
}

function stableKey(url, params) {
  const keys = Object.keys(params || {}).sort()
  const ordered = {}
  for (const k of keys) ordered[k] = params[k]
  return `${url}|${JSON.stringify(ordered)}`
}

async function cachedGet(url, { params, signal, timeout, cacheable = true } = {}) {
  const cleaned = cleanParams(params)
  const key = stableKey(url, cleaned)

  if (cacheable) {
    const hit = responseCache.get(key)
    if (hit && (Date.now() - hit.ts) < CACHE_TTL_MS) {
      // Refresh LRU insertion order
      responseCache.delete(key)
      responseCache.set(key, hit)
      return hit.data
    }
    if (inFlightRequests.has(key)) {
      return inFlightRequests.get(key)
    }
  }

  const reqPromise = api.get(url, { params: cleaned, signal, ...(timeout ? { timeout } : {}) })
    .then(r => {
      if (cacheable) {
        if (responseCache.size >= MAX_CACHE_SIZE) {
          const oldest = responseCache.keys().next().value
          if (oldest !== undefined) responseCache.delete(oldest)
        }
        responseCache.set(key, { data: r.data, ts: Date.now() })
      }
      return r.data
    })
    .finally(() => {
      inFlightRequests.delete(key)
    })

  if (cacheable && !signal) {
    inFlightRequests.set(key, reqPromise)
  }
  return reqPromise
}

export const zipptoApi = {
  invalidateCache: invalidateClientCache,

  // Health & Filters
  getHealth: (signal) => cachedGet('/health', { signal, cacheable: false }),
  getFilters: () => cachedGet('/dashboard/filters'),

  // Dashboard Overview
  getOverview: (f, signal) => cachedGet('/dashboard/overview', { params: f, signal }),
  getCityPerformance: (f, signal) => cachedGet('/dashboard/city-performance', { params: f, signal }),
  getHourlyPerformance: (f, signal) => cachedGet('/dashboard/hourly-performance', { params: f, signal }),
  getWeeklyPerformance: (f, signal) => cachedGet('/dashboard/weekly-performance', { params: f, signal }),
  getBusinessQuestions: (signal) => cachedGet('/dashboard/business-questions', { signal }),

  // Orders & Night vs Day
  getOrders: (f, signal) => cachedGet('/orders', { params: f, signal }),
  getOrdersSummary: (signal) => cachedGet('/orders/summary', { signal }),
  getNightVsDay: (f, signal) => cachedGet('/orders/night-vs-day', { params: f, signal }),

  // Revenue & Unit Economics
  getGmv: (f, signal) => cachedGet('/analytics/gmv', { params: f, signal }),
  getAov: (f, signal) => cachedGet('/analytics/aov', { params: f, signal }),
  getRefunds: (f, signal) => cachedGet('/analytics/refunds', { params: f, signal }),
  getContributionMargin: (f, signal) => cachedGet('/analytics/contribution-margin', { params: f, signal }),
  getMarginByCity: (f, signal) => cachedGet('/analytics/margin-by-city', { params: f, signal }),
  getMarginByHour: (f, signal) => cachedGet('/analytics/margin-by-hour', { params: f, signal }),
  getMarginByStore: (f, signal) => cachedGet('/analytics/margin-by-store', { params: f, signal }),
  runWhatIf: (payload, signal) => api.post('/analytics/what-if', payload, { signal }).then(r => r.data),

  // Customers & Delivery
  getRepeatRate: (f, signal) => cachedGet('/customers/repeat-rate', { params: f, signal }),
  getNightRepeatRate: (f, signal) => cachedGet('/customers/night-repeat-rate', { params: f, signal }),
  getCustomerBehavior: (f, signal) => cachedGet('/customers/behavior', { params: f, signal }),
  getOnTimePerformance: (f, signal) => cachedGet('/delivery/on-time-performance', { params: f, signal }),

  // Experiment
  getExperimentSummary: (city, signal) => cachedGet('/experiment/summary', { params: { city }, signal }),
  getExperimentByCity: (signal) => cachedGet('/experiment/by-city', { signal }),
  getRandomizationCheck: (signal) => cachedGet('/experiment/randomization-check', { signal }),
  getWeeklyExperimentEffect: (city, signal) => cachedGet('/experiment/weekly-effect', { params: { city }, signal }),

  // Data Quality & Ingestion
  getDataQualitySummary: () => cachedGet('/data-quality/summary', { cacheable: false }),
  getDataQualityIssues: () => cachedGet('/data-quality/issues', { cacheable: false }),
  getCleaningLog: () => cachedGet('/data-quality/cleaning-log', { cacheable: false }),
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
    }).then(r => { invalidateClientCache(); return r.data }),
  triggerImport: (adminKey) =>
    api.post('/data/import', null, {
      params: { confirm: true },
      timeout: 600000,
      headers: {
        'X-Zippto-Confirm': 'true',
        ...(adminKey ? { 'X-Admin-Key': adminKey } : {}),
      },
    }).then(r => { invalidateClientCache(); return r.data }),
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
    }).then(r => { invalidateClientCache(); return r.data })
  },

  // Forecast, AI & Reports
  getNightForecast: (city, signal) => cachedGet('/forecast/night-demand', { params: { city }, signal }),
  askAi: (question, signal) => api.post('/ai/ask', { question }, { signal }).then(r => r.data),
  getReportsSummary: (signal) => cachedGet('/reports/summary', { timeout: 60000, signal }),
  exportReportCsvUrl: (type = 'questions') =>
    `${import.meta.env.VITE_API_BASE_URL || '/api'}/reports/export/csv?type=${encodeURIComponent(type)}`,
}
