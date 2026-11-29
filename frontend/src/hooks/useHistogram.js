import { useState, useCallback, useEffect } from 'react';
import { getHistogram, ApiError } from '../api/searchApi.js';

export function useHistogram() {
  const [data, setData] = useState(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);

  const fetchHistogram = useCallback(async (startTimeMs, endTimeMs, intervalMs = 60000) => {
    if (!startTimeMs || !endTimeMs || endTimeMs <= startTimeMs) {
      setData({ buckets: [] });
      return;
    }

    setLoading(true);
    setError(null);

    try {
      const result = await getHistogram({ startTimeMs, endTimeMs, intervalMs });
      setData(result);
      return result;
    } catch (err) {
      const message = err instanceof ApiError ? err.message : 'Failed to fetch histogram';
      setError(message);
      setData(null);
      throw err;
    } finally {
      setLoading(false);
    }
  }, []);

  return {
    data,
    loading,
    error,
    fetchHistogram,
    buckets: data?.buckets ?? [],
  };
}