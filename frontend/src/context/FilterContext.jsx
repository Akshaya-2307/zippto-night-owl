import React, { createContext, useCallback, useContext, useEffect, useState } from 'react'
import { zipptoApi } from '../services/api'

const FilterContext = createContext(null)

export const DEFAULT_FILTERS = {
  city: 'ALL',
  period: 'POST_LAUNCH',
  startDate: '',
  endDate: '',
  week: '',
  hourBand: 'ALL',
  nightDay: 'ALL',
  experimentGroup: 'ALL',
  storeId: 'ALL',
}

export function FilterProvider({ children }) {
  const [filters, setFilters] = useState(DEFAULT_FILTERS)
  const [options, setOptions] = useState({
    cities: ['Bengaluru', 'Gurugram', 'Hyderabad', 'Mumbai'],
    stores: [],
    weeks: [],
    hourBands: ['00:00-01:00', '01:00-02:00', '02:00-03:00', '03:00-04:00', 'DAY'],
    experimentGroups: ['free_delivery', 'control'],
    minDate: '2026-08-03',
    maxDate: '2026-11-22',
  })
  const [importStatus, setImportStatus] = useState(null)

  const refreshSystemMeta = useCallback(async () => {
    try {
      const [flt, imp] = await Promise.all([
        zipptoApi.getFilters(),
        zipptoApi.getImportStatus(),
      ])
      setOptions(flt)
      setImportStatus(imp)
    } catch {
      // Backend might be restarting; individual pages surface errors cleanly
    }
  }, [])

  useEffect(() => {
    refreshSystemMeta()
  }, [refreshSystemMeta])

  const updateFilter = (key, value) => {
    setFilters(prev => {
      const next = { ...prev, [key]: value }
      if (key === 'city') next.storeId = 'ALL'
      if ((key === 'startDate' || key === 'endDate') && value) {
        next.period = 'ALL'
        next.week = ''
      }
      if (key === 'week' && value) {
        next.period = 'ALL'
        next.startDate = ''
        next.endDate = ''
      }
      if (key === 'period') {
        next.startDate = ''
        next.endDate = ''
        next.week = ''
      }
      return next
    })
  }

  const resetFilters = () => setFilters(DEFAULT_FILTERS)

  const filteredStores = filters.city === 'ALL'
    ? options.stores
    : options.stores.filter(s => s.city === filters.city)

  return (
    <FilterContext.Provider
      value={{
        filters,
        setFilters,
        updateFilter,
        resetFilters,
        options,
        filteredStores,
        importStatus,
        refreshSystemMeta,
      }}
    >
      {children}
    </FilterContext.Provider>
  )
}

export function useFilters() {
  return useContext(FilterContext)
}
