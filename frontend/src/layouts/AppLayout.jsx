import React, { useEffect, useState } from 'react'
import { NavLink, Outlet, Link, useLocation, useNavigate } from 'react-router-dom'
import { motion, AnimatePresence } from 'framer-motion'
import {
  LayoutDashboard, Moon, Sun, MapPin, Calculator, FlaskConical,
  ShieldCheck, Users, FileText, Sparkles, Filter, RotateCcw, Menu, X,
  Bell, User, Database, CheckCircle2, AlertTriangle, Search, ArrowRight,
  ChevronDown, SlidersHorizontal
} from 'lucide-react'
import { useFilters } from '../context/FilterContext'
import { useTheme } from '../context/ThemeContext'
import { BrandLogo } from '../components/BrandLogo'
import ErrorBoundary from '../components/ErrorBoundary'
import { prefetchRoute } from '../routes'
import { PageTransition, EASE_ENTERPRISE } from '../components/MotionPrimitives'
import { fmtNumber } from '../utils/format'

const PRIMARY_NAV_ITEMS = [
  { to: '/dashboard', label: 'Dashboard', icon: LayoutDashboard, desc: 'Executive overview, KPIs & trends' },
  { to: '/night-vs-day', label: 'Night vs Day', icon: Moon, desc: '00–04 IST vs daytime operations & orders' },
  { to: '/cities', label: 'City Analytics', icon: MapPin, desc: 'Bengaluru, Mumbai, Gurugram, Hyderabad' },
  { to: '/unit-economics', label: 'Unit Economics', icon: Calculator, desc: 'Contribution margin, waterfall & simulator' },
  { to: '/experiment', label: 'Experiments', icon: FlaskConical, desc: 'Free-delivery ITT evaluation & SRM' },
  { to: '/customers', label: 'Customers', icon: Users, desc: 'Repeat rates, overlap & cohorts' },
]

const MORE_NAV_ITEMS = [
  { to: '/data-quality', label: 'Data Quality', icon: ShieldCheck, desc: 'Staged ingestion & cleaning logs' },
  { to: '/reports', label: 'Reports', icon: FileText, desc: 'Management reports, 12 Qs & CSV/PDF' },
  { to: '/ai', label: 'AI Analytics', icon: Sparkles, desc: 'Grounded SQL-backed natural language Q&A' },
]

const ALL_NAV_ITEMS = [...PRIMARY_NAV_ITEMS, ...MORE_NAV_ITEMS]

export default function AppLayout() {
  const { filters, updateFilter, resetFilters, options, filteredStores, importStatus } = useFilters()
  const { dark, toggleTheme } = useTheme()
  const location = useLocation()
  const navigate = useNavigate()

  const [mobileMenuOpen, setMobileMenuOpen] = useState(false)
  const [moreOpen, setMoreOpen] = useState(false)
  const [filterMoreOpen, setFilterMoreOpen] = useState(false)
  const [notifOpen, setNotifOpen] = useState(false)
  const [profileOpen, setProfileOpen] = useState(false)
  const [searchOpen, setSearchOpen] = useState(false)
  const [searchQuery, setSearchQuery] = useState('')

  useEffect(() => {
    setMoreOpen(false)
    setFilterMoreOpen(false)
    setMobileMenuOpen(false)
    setNotifOpen(false)
    setProfileOpen(false)
  }, [location.pathname])

  useEffect(() => {
    const onKeyDown = (e) => {
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') {
        e.preventDefault()
        setSearchOpen(s => !s)
      }
      if (e.key === 'Escape') {
        setSearchOpen(false)
        setNotifOpen(false)
        setProfileOpen(false)
        setMobileMenuOpen(false)
        setMoreOpen(false)
        setFilterMoreOpen(false)
      }
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [])

  const isLanding = location.pathname === '/'
  const isMoreActive = MORE_NAV_ITEMS.some(item => item.to === location.pathname)
  const isImported = importStatus?.status === 'COMPLETED' && (importStatus?.cleanedDeliveredCount || 0) > 0
  const isImporting = importStatus?.inProgress

  const secondaryFilterCount = [
    filters.week !== '',
    filters.hourBand !== 'ALL',
    filters.experimentGroup !== 'ALL',
    filters.storeId !== 'ALL',
  ].filter(Boolean).length

  const notifications = [
    {
      id: 'import',
      tone: isImported ? 'positive' : 'warning',
      title: isImported ? 'Dataset Synchronized' : 'Dataset Pending Import',
      detail: isImported
        ? `${fmtNumber(importStatus.cleanedDeliveredCount)} delivered orders verified in MySQL 8.`
        : 'Open Data Quality to run staged ingestion.',
    },
    {
      id: 'margin',
      tone: 'warning',
      title: 'Night Margin Watch',
      detail: '02:00–04:00 IST hours & Hyderabad/Gurugram drive negative night unit economics.',
    },
    {
      id: 'exp',
      tone: 'info',
      title: 'Experiment Signal (ITT)',
      detail: 'Free delivery lifts orders (+14.85%) while compressing variable margin/user.',
    },
  ]

  const matchingNav = [
    { to: '/', label: 'Overview Landing', icon: Sparkles, desc: 'Platform introduction & live highlights' },
    ...ALL_NAV_ITEMS,
  ].filter(item =>
    item.label.toLowerCase().includes(searchQuery.toLowerCase()) ||
    item.desc.toLowerCase().includes(searchQuery.toLowerCase())
  )

  return (
    <div className="z-app-shell">
      {/* Three-Section Enterprise Top Navigation Header */}
      <header className="z-top-header">
        <div className="z-header-inner">
          {/* LEFT: Brand Logo & Subtitle */}
          <div className="z-header-left">
            <button
              type="button"
              className="z-icon-btn z-mobile-toggle"
              onClick={() => setMobileMenuOpen(o => !o)}
              aria-label="Toggle navigation menu"
              aria-expanded={mobileMenuOpen}
            >
              {mobileMenuOpen ? <X className="h-4 w-4" /> : <Menu className="h-4 w-4" />}
            </button>
            <Link to="/" style={{ textDecoration: 'none' }}>
              <BrandLogo />
            </Link>
          </div>

          {/* CENTER: 6 Primary Routes + More Dropdown */}
          <nav className="z-nav-list" aria-label="Primary Navigation">
            {PRIMARY_NAV_ITEMS.map(({ to, label, icon: Icon }) => {
              const active = location.pathname === to
              return (
                <NavLink
                  key={to}
                  to={to}
                  onMouseEnter={() => prefetchRoute(to)}
                  onFocus={() => prefetchRoute(to)}
                  className={`z-nav-link ${active ? 'active' : ''}`}
                >
                  <Icon className="h-3.5 w-3.5 shrink-0" />
                  <span>{label}</span>
                  {active && (
                    <motion.span
                      layoutId="z-nav-active-pill"
                      transition={{ duration: 0.18, ease: EASE_ENTERPRISE }}
                      className="z-nav-active-bar"
                    />
                  )}
                </NavLink>
              )
            })}

            <div className="z-nav-more-wrap">
              <button
                type="button"
                onClick={() => {
                  setMoreOpen(o => !o)
                  setNotifOpen(false)
                  setProfileOpen(false)
                }}
                aria-expanded={moreOpen}
                aria-haspopup="menu"
                className={`z-nav-link ${isMoreActive ? 'active' : ''}`}
              >
                <span>More</span>
                <ChevronDown className={`h-3.5 w-3.5 transition-transform duration-150 ${moreOpen ? 'rotate-180' : ''}`} />
                {isMoreActive && (
                  <motion.span
                    layoutId="z-nav-active-pill"
                    transition={{ duration: 0.18, ease: EASE_ENTERPRISE }}
                    className="z-nav-active-bar"
                  />
                )}
              </button>

              <AnimatePresence>
                {moreOpen && (
                  <motion.div
                    initial={{ opacity: 0, y: 4 }}
                    animate={{ opacity: 1, y: 0 }}
                    exit={{ opacity: 0, y: 4 }}
                    transition={{ duration: 0.16, ease: EASE_ENTERPRISE }}
                    className="z-nav-dropdown"
                    role="menu"
                  >
                    {MORE_NAV_ITEMS.map(({ to, label, icon: Icon, desc }) => {
                      const active = location.pathname === to
                      return (
                        <NavLink
                          key={to}
                          to={to}
                          onMouseEnter={() => prefetchRoute(to)}
                          onFocus={() => prefetchRoute(to)}
                          onClick={() => setMoreOpen(false)}
                          className={`z-nav-dropdown-item ${active ? 'active' : ''}`}
                          role="menuitem"
                        >
                          <div className="z-kpi-icon mt-0.5"><Icon className="h-3.5 w-3.5" /></div>
                          <div className="min-w-0">
                            <div className="text-[13px] font-semibold leading-tight">{label}</div>
                            <div className="text-[11px] mt-0.5 leading-snug" style={{ color: 'var(--text-secondary)' }}>
                              {desc}
                            </div>
                          </div>
                        </NavLink>
                      )
                    })}
                  </motion.div>
                )}
              </AnimatePresence>
            </div>
          </nav>

          {/* RIGHT: Order Count, Search, Notifications, Theme Toggle, Profile */}
          <div className="z-header-right">
            <Link
              to="/data-quality"
              className={`z-badge z-status-pill ${
                isImporting ? 'z-badge-info' : isImported ? 'z-badge-positive' : 'z-badge-warning'
              }`}
              style={{ textDecoration: 'none' }}
              title="Dataset ingestion status"
            >
              <Database className="h-3 w-3" />
              {isImporting
                ? `Importing ${importStatus?.progressPct || 0}%`
                : isImported
                ? `${fmtNumber(importStatus.cleanedDeliveredCount)} orders`
                : 'Not Imported'}
            </Link>

            <button
              type="button"
              onClick={() => {
                setSearchOpen(true)
                setNotifOpen(false)
                setProfileOpen(false)
                setMoreOpen(false)
              }}
              className="z-search-trigger"
              aria-label="Quick search"
            >
              <Search className="h-3.5 w-3.5" />
              <span className="z-search-trigger-label">Search</span>
              <span className="z-kbd">Ctrl K</span>
            </button>

            <div className="relative">
              <button
                type="button"
                onClick={() => {
                  setNotifOpen(o => !o)
                  setProfileOpen(false)
                  setMoreOpen(false)
                }}
                className="z-icon-btn"
                aria-label="Notifications"
              >
                <Bell className="h-4 w-4" />
                <span
                  className="absolute top-2 right-2 h-1.5 w-1.5 rounded-full"
                  style={{ backgroundColor: 'var(--accent-primary)' }}
                />
              </button>
              <AnimatePresence>
                {notifOpen && (
                  <motion.div
                    initial={{ opacity: 0, y: 4 }}
                    animate={{ opacity: 1, y: 0 }}
                    exit={{ opacity: 0, y: 4 }}
                    transition={{ duration: 0.16, ease: EASE_ENTERPRISE }}
                    className="z-popover"
                  >
                    <div className="flex items-center justify-between pb-2 mb-2" style={{ borderBottom: '1px solid var(--border-subtle)' }}>
                      <span className="z-card-title">System &amp; BI Alerts</span>
                      <button
                        onClick={() => setNotifOpen(false)}
                        className="text-xs font-medium bg-transparent border-0 cursor-pointer"
                        style={{ color: 'var(--text-secondary)' }}
                      >
                        Close
                      </button>
                    </div>
                    <div className="space-y-2">
                      {notifications.map(n => (
                        <div
                          key={n.id}
                          className="flex items-start gap-2 rounded-md p-2.5 text-xs"
                          style={{ backgroundColor: 'var(--bg-primary)' }}
                        >
                          {n.tone === 'positive'
                            ? <CheckCircle2 className="h-4 w-4 shrink-0 mt-0.5" style={{ color: 'var(--color-success)' }} />
                            : n.tone === 'warning'
                            ? <AlertTriangle className="h-4 w-4 shrink-0 mt-0.5" style={{ color: 'var(--color-warning)' }} />
                            : <Sparkles className="h-4 w-4 shrink-0 mt-0.5" style={{ color: 'var(--accent-primary)' }} />}
                          <div>
                            <div className="font-semibold" style={{ color: 'var(--text-primary)' }}>{n.title}</div>
                            <div className="mt-0.5" style={{ color: 'var(--text-secondary)', fontSize: '11px' }}>{n.detail}</div>
                          </div>
                        </div>
                      ))}
                    </div>
                  </motion.div>
                )}
              </AnimatePresence>
            </div>

            <button
              type="button"
              onClick={toggleTheme}
              className="z-icon-btn"
              aria-label="Toggle dark mode"
              title={dark ? 'Switch to light mode' : 'Switch to dark mode'}
            >
              {dark ? <Sun className="h-4 w-4" style={{ color: 'var(--color-warning)' }} /> : <Moon className="h-4 w-4" />}
            </button>

            <div className="relative">
              <button
                type="button"
                onClick={() => {
                  setProfileOpen(o => !o)
                  setNotifOpen(false)
                  setMoreOpen(false)
                }}
                className="z-btn z-btn-secondary"
                style={{ padding: '0 10px' }}
                aria-label="User profile"
              >
                <span
                  className="flex h-5 w-5 items-center justify-center rounded"
                  style={{ backgroundColor: 'var(--accent-primary)', color: 'var(--accent-primary-text)' }}
                >
                  <User className="h-3 w-3" />
                </span>
                <span className="hidden md:inline">BI Analyst</span>
              </button>
              <AnimatePresence>
                {profileOpen && (
                  <motion.div
                    initial={{ opacity: 0, y: 4 }}
                    animate={{ opacity: 1, y: 0 }}
                    exit={{ opacity: 0, y: 4 }}
                    transition={{ duration: 0.16, ease: EASE_ENTERPRISE }}
                    className="z-popover"
                    style={{ width: '240px' }}
                  >
                    <div className="font-semibold text-xs" style={{ color: 'var(--text-primary)' }}>Zippto BI Workspace</div>
                    <div className="text-[11px] mt-0.5" style={{ color: 'var(--text-secondary)' }}>Enterprise Analytics Session</div>
                    <div className="mt-2.5 pt-2.5 space-y-1.5 text-[11px]" style={{ borderTop: '1px solid var(--border-subtle)', color: 'var(--text-secondary)' }}>
                      <div className="flex justify-between">
                        <span>Timezone</span>
                        <span className="font-semibold" style={{ color: 'var(--text-primary)' }}>Asia/Kolkata (IST)</span>
                      </div>
                      <div className="flex justify-between">
                        <span>Backend</span>
                        <span className="font-semibold" style={{ color: 'var(--color-success)' }}>Spring Boot + MySQL 8</span>
                      </div>
                      <div className="flex justify-between">
                        <span>Dataset</span>
                        <span className="font-semibold" style={{ color: 'var(--text-primary)' }}>v1.1 (16 Weeks)</span>
                      </div>
                    </div>
                  </motion.div>
                )}
              </AnimatePresence>
            </div>
          </div>
        </div>

        <AnimatePresence>
          {mobileMenuOpen && (
            <motion.div
              initial={{ opacity: 0, height: 0 }}
              animate={{ opacity: 1, height: 'auto' }}
              exit={{ opacity: 0, height: 0 }}
              transition={{ duration: 0.18, ease: EASE_ENTERPRISE }}
              className="z-mobile-drawer overflow-hidden"
            >
              <div className="z-mobile-nav-grid">
                {ALL_NAV_ITEMS.map(({ to, label, icon: Icon }) => (
                  <NavLink
                    key={to}
                    to={to}
                    onClick={() => setMobileMenuOpen(false)}
                    className={({ isActive }) => `z-mobile-nav-link ${isActive ? 'active' : ''}`}
                  >
                    <Icon className="h-4 w-4 shrink-0" />
                    <span>{label}</span>
                  </NavLink>
                ))}
              </div>
            </motion.div>
          )}
        </AnimatePresence>
      </header>

      {/* Rebuilt Filter Toolbar (Consistent 40px Controls & Progressive Disclosure) */}
      {!isLanding && (
        <div className="z-filter-strip no-print">
          <div className="z-filter-inner">
            <div className="z-filter-controls">
              <div className="z-filter-label">
                <Filter className="h-3.5 w-3.5" style={{ color: 'var(--accent-primary)' }} />
                <span>Global Filters</span>
              </div>

              <SelectFilter
                label="Period"
                value={filters.period}
                onChange={v => updateFilter('period', v)}
                options={[
                  { value: 'POST_LAUNCH', label: 'Since Launch (Wk 9–16)' },
                  { value: 'ALL', label: 'All 16 Weeks' },
                  { value: 'PRE_LAUNCH', label: 'Pre-Launch (Wk 1–8)' },
                ]}
              />

              <div className="z-filter-dates">
                <input
                  type="date"
                  aria-label="Start Date"
                  value={filters.startDate}
                  min={options.minDate || '2026-08-03'}
                  max={options.maxDate || '2026-11-22'}
                  onChange={e => updateFilter('startDate', e.target.value)}
                  className="z-input"
                />
                <span className="text-xs px-0.5" style={{ color: 'var(--text-muted)' }}>–</span>
                <input
                  type="date"
                  aria-label="End Date"
                  value={filters.endDate}
                  min={options.minDate || '2026-08-03'}
                  max={options.maxDate || '2026-11-22'}
                  onChange={e => updateFilter('endDate', e.target.value)}
                  className="z-input"
                />
              </div>

              <SelectFilter
                label="City"
                value={filters.city}
                onChange={v => updateFilter('city', v)}
                options={[{ value: 'ALL', label: 'All Cities' }, ...(options.cities || []).map(c => ({ value: c, label: c }))]}
              />

              <SelectFilter
                label="Segment"
                value={filters.nightDay}
                onChange={v => updateFilter('nightDay', v)}
                options={[
                  { value: 'ALL', label: 'Night + Day' },
                  { value: 'NIGHT', label: 'Night (00–04 IST)' },
                  { value: 'DAY', label: 'Day Orders' },
                ]}
              />

              {/* Wide Desktop Inline Secondary Controls */}
              <div className="z-filter-inline-secondary">
                <SelectFilter
                  label="Week"
                  value={filters.week}
                  onChange={v => updateFilter('week', v)}
                  options={[
                    { value: '', label: 'All Weeks' },
                    ...(options.weeks || []).map(w => ({
                      value: String(w.week),
                      label: `W${w.week} (${w.startDate?.slice(5)})`,
                    })),
                  ]}
                />
                <SelectFilter
                  label="Hour Band"
                  value={filters.hourBand}
                  onChange={v => updateFilter('hourBand', v)}
                  options={[
                    { value: 'ALL', label: 'All Hour Bands' },
                    ...(options.hourBands || []).map(b => ({ value: b, label: b })),
                  ]}
                />
                <SelectFilter
                  label="Arm"
                  value={filters.experimentGroup}
                  onChange={v => updateFilter('experimentGroup', v)}
                  options={[
                    { value: 'ALL', label: 'All Exp. Arms' },
                    { value: 'free_delivery', label: 'Free Delivery' },
                    { value: 'control', label: 'Control (₹25)' },
                  ]}
                />
                <SelectFilter
                  label="Store"
                  value={filters.storeId}
                  onChange={v => updateFilter('storeId', v)}
                  options={[
                    { value: 'ALL', label: 'All Stores' },
                    ...filteredStores.map(s => ({
                      value: s.storeId,
                      label: `${s.storeId}${s.nightEnabled ? ' (Night)' : ''}`,
                    })),
                  ]}
                />
              </div>
            </div>

            <div className="z-filter-actions">
              {/* Compact Viewports More Filters Popover */}
              <div className="z-filter-more-wrap">
                <button
                  type="button"
                  onClick={() => setFilterMoreOpen(o => !o)}
                  aria-expanded={filterMoreOpen}
                  className="z-btn z-btn-secondary z-btn-filter z-filter-popover-toggle"
                >
                  <SlidersHorizontal className="h-3.5 w-3.5" />
                  <span>More Filters</span>
                  {secondaryFilterCount > 0 && (
                    <span className="z-badge z-badge-info">{secondaryFilterCount}</span>
                  )}
                </button>

                <AnimatePresence>
                  {filterMoreOpen && (
                    <motion.div
                      initial={{ opacity: 0, y: 4 }}
                      animate={{ opacity: 1, y: 0 }}
                      exit={{ opacity: 0, y: 4 }}
                      transition={{ duration: 0.16, ease: EASE_ENTERPRISE }}
                      className="z-filter-popover"
                    >
                      <div className="flex items-center justify-between pb-2" style={{ borderBottom: '1px solid var(--border-subtle)' }}>
                        <span className="z-card-title">Additional Dimensions</span>
                        <button
                          type="button"
                          onClick={() => setFilterMoreOpen(false)}
                          className="text-xs font-medium bg-transparent border-0 cursor-pointer"
                          style={{ color: 'var(--text-secondary)' }}
                        >
                          Done
                        </button>
                      </div>
                      <div className="space-y-2.5">
                        <div>
                          <label className="z-kpi-label block mb-1">Week</label>
                          <select
                            aria-label="Week"
                            value={filters.week}
                            onChange={e => updateFilter('week', e.target.value)}
                            className="z-select w-full"
                          >
                            <option value="">All Weeks</option>
                            {(options.weeks || []).map(w => (
                              <option key={w.week} value={String(w.week)}>
                                {`Week ${w.week} (${w.startDate} to ${w.endDate})`}
                              </option>
                            ))}
                          </select>
                        </div>
                        <div>
                          <label className="z-kpi-label block mb-1">Hour Band</label>
                          <select
                            aria-label="Hour Band"
                            value={filters.hourBand}
                            onChange={e => updateFilter('hourBand', e.target.value)}
                            className="z-select w-full"
                          >
                            <option value="ALL">All Hour Bands</option>
                            {(options.hourBands || []).map(b => (
                              <option key={b} value={b}>{b}</option>
                            ))}
                          </select>
                        </div>
                        <div>
                          <label className="z-kpi-label block mb-1">Experiment Arm</label>
                          <select
                            aria-label="Arm"
                            value={filters.experimentGroup}
                            onChange={e => updateFilter('experimentGroup', e.target.value)}
                            className="z-select w-full"
                          >
                            <option value="ALL">All Exp. Arms</option>
                            <option value="free_delivery">Free Delivery</option>
                            <option value="control">Control (₹25)</option>
                          </select>
                        </div>
                        <div>
                          <label className="z-kpi-label block mb-1">Store</label>
                          <select
                            aria-label="Store"
                            value={filters.storeId}
                            onChange={e => updateFilter('storeId', e.target.value)}
                            className="z-select w-full"
                          >
                            <option value="ALL">All Stores</option>
                            {filteredStores.map(s => (
                              <option key={s.storeId} value={s.storeId}>
                                {`${s.storeId}${s.nightEnabled ? ' (Night)' : ''}`}
                              </option>
                            ))}
                          </select>
                        </div>
                      </div>
                    </motion.div>
                  )}
                </AnimatePresence>
              </div>

              <button
                type="button"
                onClick={resetFilters}
                className="z-btn z-btn-secondary z-btn-filter"
              >
                <RotateCcw className="h-3.5 w-3.5" />
                Reset
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Command Palette Search Modal */}
      <AnimatePresence>
        {searchOpen && (
          <motion.div
            initial={{ opacity: 0 }}
            animate={{ opacity: 1 }}
            exit={{ opacity: 0 }}
            transition={{ duration: 0.16 }}
            className="z-modal-backdrop"
            onClick={() => setSearchOpen(false)}
          >
            <motion.div
              initial={{ opacity: 0, y: -6 }}
              animate={{ opacity: 1, y: 0 }}
              exit={{ opacity: 0, y: -6 }}
              transition={{ duration: 0.18, ease: EASE_ENTERPRISE }}
              className="z-modal"
              onClick={e => e.stopPropagation()}
            >
              <div className="z-search-wrap w-full">
                <Search className="h-4 w-4 z-search-icon" />
                <input
                  autoFocus
                  value={searchQuery}
                  onChange={e => setSearchQuery(e.target.value)}
                  placeholder="Jump to any analytics workspace..."
                  className="z-input z-input-lg z-search-input w-full"
                  style={{ width: '100%' }}
                />
              </div>
              <div className="mt-3 space-y-1 max-h-72 overflow-y-auto">
                {matchingNav.map(item => {
                  const Icon = item.icon
                  return (
                    <button
                      key={item.to}
                      onClick={() => {
                        navigate(item.to)
                        setSearchOpen(false)
                        setSearchQuery('')
                      }}
                      className="w-full flex items-center justify-between gap-3 rounded-md p-2.5 text-left border-0 bg-transparent cursor-pointer transition"
                      style={{ color: 'var(--text-primary)' }}
                      onMouseEnter={e => e.currentTarget.style.backgroundColor = 'var(--nav-hover-bg)'}
                      onMouseLeave={e => e.currentTarget.style.backgroundColor = 'transparent'}
                    >
                      <div className="flex items-center gap-2.5">
                        <div className="z-kpi-icon"><Icon className="h-4 w-4" /></div>
                        <div>
                          <div className="text-xs font-semibold">{item.label}</div>
                          <div className="text-[11px]" style={{ color: 'var(--text-secondary)' }}>{item.desc}</div>
                        </div>
                      </div>
                      <ArrowRight className="h-3.5 w-3.5" style={{ color: 'var(--text-muted)' }} />
                    </button>
                  )
                })}
                {matchingNav.length === 0 && (
                  <div className="py-6 text-center text-xs" style={{ color: 'var(--text-secondary)' }}>
                    No matching views. Try asking in{' '}
                    <button
                      className="underline bg-transparent border-0 cursor-pointer font-semibold"
                      style={{ color: 'var(--accent-primary)' }}
                      onClick={() => { navigate('/ai'); setSearchOpen(false) }}
                    >
                      AI Analytics
                    </button>.
                  </div>
                )}
              </div>
            </motion.div>
          </motion.div>
        )}
      </AnimatePresence>

      {/* Main Content */}
      <main className="z-main-content">
        <div className="z-container">
          <ErrorBoundary>
            <PageTransition key={location.pathname}>
              <Outlet />
            </PageTransition>
          </ErrorBoundary>
        </div>
      </main>
    </div>
  )
}

function SelectFilter({ label, value, onChange, options }) {
  return (
    <select aria-label={label} value={value} onChange={e => onChange(e.target.value)} className="z-select">
      {options.map(o => (
        <option key={o.value} value={o.value}>{o.label}</option>
      ))}
    </select>
  )
}
