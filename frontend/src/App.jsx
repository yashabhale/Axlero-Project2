import { useEffect, useReducer, useRef, useState } from 'react'
import { Activity, AlertTriangle, ChevronDown, Clock3, Database, Radio, Server, Zap } from 'lucide-react'
import { fetchLogs, parseLogSearch } from './api/logApi.js'
import { isFocusSearchShortcut, isSubmitSearchShortcut } from './api/uiShortcuts.js'
import { calculateLogAnalytics, getLogAnalyticsDisplay } from './api/logAnalytics.js'
import {
  createInitialLogExplorerState,
  logExplorerReducer,
  LOG_PAGE_SIZE,
} from './api/logExplorerReducer.js'
import ResultsTable from './components/ResultsTable.jsx'
import SearchPanel from './components/SearchPanel.jsx'
import Sidebar from './components/Sidebar.jsx'
import StatCard from './components/StatCard.jsx'
import Topbar from './components/Topbar.jsx'

export default function App() {
  const [explorer, dispatch] = useReducer(
    logExplorerReducer,
    undefined,
    createInitialLogExplorerState,
  )
  const [query, setQuery] = useState('')
  const [queryError, setQueryError] = useState(null)
  const [mobileSidebarOpen, setMobileSidebarOpen] = useState(false)
  const requestSequence = useRef(0)
  const searchInputRef = useRef(null)

  useEffect(() => {
    const controller = new AbortController()
    const requestId = ++requestSequence.current
    const endTime = Date.now()

    dispatch({ type: 'request-started', requestId })
    fetchLogs({
      ...explorer.filters,
      startTime: endTime - explorer.rangeHours * 60 * 60 * 1000,
      endTime,
      limit: LOG_PAGE_SIZE,
      offset: explorer.page * LOG_PAGE_SIZE,
    }, { signal: controller.signal })
      .then((result) => dispatch({ type: 'request-succeeded', requestId, result }))
      .catch((error) => {
        if (controller.signal.aborted || error?.name === 'AbortError') return
        dispatch({
          type: 'request-failed',
          requestId,
          error: error instanceof Error ? error.message : 'Unable to load logs.',
        })
      })

    return () => controller.abort()
  }, [explorer.filters, explorer.page, explorer.rangeHours, explorer.refreshToken])

  useEffect(() => {
    function handleSearchShortcut(event) {
      if (isFocusSearchShortcut(event)) {
        event.preventDefault()
        searchInputRef.current?.focus()
      }
      if (isSubmitSearchShortcut(event)) {
        event.preventDefault()
        runSearch(query)
      }
    }

    window.addEventListener('keydown', handleSearchShortcut)
    return () => window.removeEventListener('keydown', handleSearchShortcut)
  }, [query])

  function runSearch(nextQuery = query) {
    setQuery(nextQuery)
    try {
      const filters = parseLogSearch(nextQuery)
      setQueryError(null)
      dispatch({ type: 'filters-changed', filters })
    } catch (error) {
      setQueryError(error instanceof Error ? error.message : 'Invalid search query.')
    }
  }

  function clearFilters() {
    setQuery('')
    setQueryError(null)
    dispatch({ type: 'filters-cleared' })
  }

  const timeRangeLabel = `Last ${explorer.rangeHours} ${explorer.rangeHours === 1 ? 'hour' : 'hours'}`
  const apiStatus = explorer.error
    ? 'Backend unavailable'
    : explorer.loading
      ? 'Loading logs'
      : 'Backend connected'
  const analytics = calculateLogAnalytics(explorer.logs, explorer.totalCount)
  const analyticsDisplay = getLogAnalyticsDisplay(analytics, explorer)
  const stats = [
    {
      label: 'Matching logs',
      value: analyticsDisplay.matchingLogCount,
      detail: analyticsDisplay.matchingLogDetail,
      tone: 'blue',
      icon: Database,
    },
    {
      label: 'Visible logs',
      value: analyticsDisplay.pageLogCount,
      detail: analyticsDisplay.pageDetail,
      tone: 'violet',
      icon: Server,
    },
    {
      label: 'Error rate (page)',
      value: analyticsDisplay.pageErrorRate,
      detail: analyticsDisplay.pageDetail,
      tone: 'red',
      icon: AlertTriangle,
    },
    {
      label: 'Avg. response (page)',
      value: analyticsDisplay.pageAverageResponseTime,
      detail: analyticsDisplay.pageDetail,
      tone: 'green',
      icon: Zap,
    },
  ]

  return (
    <div className={`app-shell${mobileSidebarOpen ? ' sidebar-open' : ''}`}>
      {mobileSidebarOpen && <button className="mobile-backdrop" type="button" aria-label="Close navigation" onClick={() => setMobileSidebarOpen(false)} />}
      <Sidebar />
      <main className="main-panel">
        <Topbar
          mobileSidebarOpen={mobileSidebarOpen}
          onMenuClick={() => setMobileSidebarOpen((open) => !open)}
          onSearchClick={() => searchInputRef.current?.focus()}
        />
        <div className="workspace">
          <SearchPanel
            searchInputRef={searchInputRef}
            query={query}
            onQueryChange={setQuery}
            onSearch={runSearch}
            onClear={clearFilters}
            rangeHours={explorer.rangeHours}
            onRangeChange={(rangeHours) => dispatch({ type: 'range-changed', rangeHours })}
            validationError={queryError}
          />

          <section className="stats-grid" aria-label="Log analytics">
            {stats.map((stat) => <StatCard key={stat.label} {...stat} />)}
          </section>

          <div className="results-toolbar">
            <div className="stream-status">
              <span className="stream-pulse"><Radio size={13} /></span>
              <span>Source: <strong>Backend API</strong></span>
              <span className="stream-divider" />
              <span className={`ingestion-status${explorer.error ? ' api-status-error' : explorer.loading ? ' api-status-pending' : ''}`}>
                <span /> {apiStatus}
              </span>
            </div>
            <div className="results-toolbar-actions">
              <span className="environment-label">DATA SOURCE</span>
              <button className="environment-button" type="button" disabled>
                <span className="environment-dot" /> Backend API <ChevronDown size={13} />
              </button>
              <button
                className="refresh-button"
                type="button"
                aria-label="Refresh logs"
                onClick={() => dispatch({ type: 'refresh' })}
              >
                <Activity size={15} />
              </button>
            </div>
          </div>

          <ResultsTable
            logs={explorer.logs}
            totalLogs={explorer.totalCount}
            page={explorer.page}
            pageSize={LOG_PAGE_SIZE}
            loading={explorer.loading}
            error={explorer.error}
            onRetry={() => dispatch({ type: 'refresh' })}
            onPageChange={(page) => dispatch({ type: 'page-changed', page })}
          />
          <footer className="workspace-footer">
            <span><Database size={12} /> Results from the backend API</span>
            <span><Clock3 size={12} /> {timeRangeLabel} <ChevronDown size={11} /></span>
          </footer>
        </div>
      </main>
    </div>
  )
}
