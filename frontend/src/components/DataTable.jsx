import React, { useMemo, useState } from 'react'
import { ArrowUpDown, ArrowUp, ArrowDown, Search, ChevronLeft, ChevronRight } from 'lucide-react'

/**
 * Reusable enterprise DataTable with sticky headers, alternating rows,
 * client-side column sorting, optional search, and optional pagination.
 */
export function DataTable({
  columns,
  rows = [],
  rowKey,
  initialSort = null,
  searchable = false,
  searchPlaceholder = 'Filter table rows...',
  pageSize = 0,
  scrollable = false,
  maxHeight = '380px',
  onRowClick,
  isRowSelected,
  isRowHighlighted,
}) {
  const [sort, setSort] = useState(initialSort)
  const [query, setQuery] = useState('')
  const [page, setPage] = useState(0)

  const filtered = useMemo(() => {
    if (!query.trim()) return rows
    const q = query.trim().toLowerCase()
    return rows.filter(r =>
      columns.some(col => {
        const val = typeof col.sortValue === 'function' ? col.sortValue(r) : r[col.key]
        return val !== null && val !== undefined && String(val).toLowerCase().includes(q)
      })
    )
  }, [rows, columns, query])

  const sorted = useMemo(() => {
    if (!sort || !sort.key) return filtered
    const col = columns.find(c => c.key === sort.key)
    if (!col) return filtered
    const dir = sort.dir === 'asc' ? 1 : -1
    return [...filtered].sort((a, b) => {
      const av = typeof col.sortValue === 'function' ? col.sortValue(a) : a[col.key]
      const bv = typeof col.sortValue === 'function' ? col.sortValue(b) : b[col.key]
      if (av === bv) return 0
      if (av === null || av === undefined) return 1
      if (bv === null || bv === undefined) return -1
      const an = Number(av)
      const bn = Number(bv)
      if (!Number.isNaN(an) && !Number.isNaN(bn) && typeof av !== 'boolean' && typeof bv !== 'boolean') {
        return (an - bn) * dir
      }
      return String(av).localeCompare(String(bv)) * dir
    })
  }, [filtered, columns, sort])

  const totalPages = pageSize > 0 ? Math.max(1, Math.ceil(sorted.length / pageSize)) : 1
  const safePage = Math.min(page, totalPages - 1)
  const visible = pageSize > 0 ? sorted.slice(safePage * pageSize, (safePage + 1) * pageSize) : sorted

  const toggleSort = (key) => {
    setSort(prev => {
      if (!prev || prev.key !== key) return { key, dir: 'desc' }
      return { key, dir: prev.dir === 'desc' ? 'asc' : 'desc' }
    })
  }

  return (
    <div>
      {searchable && (
        <div className="mb-3 flex items-center justify-between gap-2 flex-wrap">
          <div className="z-search-wrap">
            <Search className="h-3.5 w-3.5 z-search-icon" />
            <input
              value={query}
              onChange={e => { setQuery(e.target.value); setPage(0) }}
              placeholder={searchPlaceholder}
              className="z-input z-search-input"
            />
          </div>
          <span className="text-[11px]" style={{ color: 'var(--text-secondary)' }}>
            Showing {visible.length} of {sorted.length} rows
          </span>
        </div>
      )}

      <div
        className={`z-table-wrap ${scrollable ? 'z-table-scroll' : ''}`}
        style={scrollable ? { maxHeight } : undefined}
      >
        <table className="z-table">
          <thead>
            <tr>
              {columns.map(col => {
                const isSorted = sort?.key === col.key
                const canSort = col.sortable !== false
                return (
                  <th
                    key={col.key}
                    className={col.align === 'right' ? 'z-num' : ''}
                    style={col.align === 'center' ? { textAlign: 'center' } : undefined}
                  >
                    {canSort ? (
                      <button
                        type="button"
                        onClick={() => toggleSort(col.key)}
                        className="z-th-btn"
                      >
                        <span>{col.label}</span>
                        {isSorted
                          ? (sort.dir === 'asc' ? <ArrowUp className="h-3 w-3" /> : <ArrowDown className="h-3 w-3" />)
                          : <ArrowUpDown className="h-3 w-3 opacity-45" />}
                      </button>
                    ) : (
                      col.label
                    )}
                  </th>
                )
              })}
            </tr>
          </thead>
          <tbody>
            {visible.map((row, idx) => {
              const key = typeof rowKey === 'function' ? rowKey(row, idx) : (row[rowKey] ?? idx)
              const selected = isRowSelected ? isRowSelected(row) : false
              const highlighted = isRowHighlighted ? isRowHighlighted(row) : false
              return (
                <tr
                  key={key}
                  onClick={onRowClick ? () => onRowClick(row) : undefined}
                  className={`${onRowClick ? 'cursor-pointer' : ''} ${selected ? 'is-selected' : ''} ${highlighted ? 'is-highlight' : ''}`}
                >
                  {columns.map(col => (
                    <td
                      key={col.key}
                      className={`${col.align === 'right' ? 'z-num' : ''} ${col.cellClass || ''}`}
                      style={col.align === 'center' ? { textAlign: 'center' } : col.style ? col.style(row) : undefined}
                    >
                      {col.render ? col.render(row) : row[col.key]}
                    </td>
                  ))}
                </tr>
              )
            })}
            {visible.length === 0 && (
              <tr>
                <td colSpan={columns.length} className="text-center py-6" style={{ color: 'var(--text-secondary)' }}>
                  No matching rows found.
                </td>
              </tr>
            )}
          </tbody>
        </table>
      </div>

      {pageSize > 0 && sorted.length > pageSize && (
        <div className="z-pagination">
          <span>Page {safePage + 1} of {totalPages} ({sorted.length} total)</span>
          <div className="flex items-center gap-1.5">
            <button
              type="button"
              disabled={safePage <= 0}
              onClick={() => setPage(p => Math.max(0, p - 1))}
              className="z-icon-btn"
              aria-label="Previous page"
            >
              <ChevronLeft className="h-3.5 w-3.5" />
            </button>
            <button
              type="button"
              disabled={safePage + 1 >= totalPages}
              onClick={() => setPage(p => Math.min(totalPages - 1, p + 1))}
              className="z-icon-btn"
              aria-label="Next page"
            >
              <ChevronRight className="h-3.5 w-3.5" />
            </button>
          </div>
        </div>
      )}
    </div>
  )
}
