import { api, ApiError } from './client.js';

export async function searchLogs(params) {
  const {
    query = '',
    startTimeMs,
    endTimeMs,
    sortField = 'timestamp',
    sortDesc = true,
    page = 0,
    pageSize = 50,
  } = params;

  const body = {
    query,
    startTimeMs: startTimeMs || 0,
    endTimeMs: endTimeMs || 0,
    sortField,
    sortDesc,
    page,
    pageSize,
  };

  return api.post('/search', body);
}

export async function getHistogram(params) {
  const { startTimeMs, endTimeMs, intervalMs = 60000 } = params;

  const searchParams = new URLSearchParams({
    start: String(startTimeMs),
    end: String(endTimeMs),
    interval: String(intervalMs),
  });

  return api.get(`/histogram?${searchParams.toString()}`);
}

export { ApiError };