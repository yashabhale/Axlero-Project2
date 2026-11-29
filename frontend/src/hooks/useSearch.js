import { useState, useCallback, useEffect } from 'react';
import { searchLogs, ApiError } from '../api/searchApi.js';

export function useSearch() {
  const [results, setResults] = useState(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);
  const [searchParams, setSearchParams] = useState({
    query: '',
    startTimeMs: 0,
    endTimeMs: 0,
    sortField: 'timestamp',
    sortDesc: true,
    page: 0,
    pageSize: 50,
  });

  const executeSearch = useCallback(async (params = {}) => {
    const mergedParams = { ...searchParams, ...params };
    setLoading(true);
    setError(null);

    try {
      const data = await searchLogs(mergedParams);
      setResults(data);
      setSearchParams(mergedParams);
      return data;
    } catch (err) {
      const message = err instanceof ApiError ? err.message : 'Search failed';
      setError(message);
      setResults(null);
      throw err;
    } finally {
      setLoading(false);
    }
  }, [searchParams]);

  const loadMore = useCallback(async () => {
    if (!results || !results.hasMore || loading) return;
    return executeSearch({ page: results.page + 1 });
  }, [results, loading, executeSearch]);

  const setQuery = useCallback((query) => {
    executeSearch({ query, page: 0 });
  }, [executeSearch]);

  const setTimeRange = useCallback((startTimeMs, endTimeMs) => {
    executeSearch({ startTimeMs, endTimeMs, page: 0 });
  }, [executeSearch]);

  const setSort = useCallback((sortField, sortDesc) => {
    executeSearch({ sortField, sortDesc, page: 0 });
  }, [executeSearch]);

  const clearResults = useCallback(() => {
    setResults(null);
    setError(null);
  }, []);

  return {
    results,
    loading,
    error,
    searchParams,
    executeSearch,
    loadMore,
    setQuery,
    setTimeRange,
    setSort,
    clearResults,
    hasMore: results?.hasMore ?? false,
    totalHits: results?.totalHits ?? 0,
  };
}