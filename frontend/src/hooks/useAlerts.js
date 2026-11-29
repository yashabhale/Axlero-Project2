import { useState, useCallback, useEffect } from 'react';
import {
  listAlerts,
  getAlert,
  createAlert,
  updateAlert,
  deleteAlert,
  getAlertHistory,
  triggerAlert,
  acknowledgeAlert,
  ApiError,
} from '../api/alertApi.js';

export function useAlerts() {
  const [alerts, setAlerts] = useState([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);
  const [selectedAlert, setSelectedAlert] = useState(null);
  const [alertHistory, setAlertHistory] = useState([]);
  const [historyLoading, setHistoryLoading] = useState(false);

  const fetchAlerts = useCallback(async (enabledOnly = false) => {
    setLoading(true);
    setError(null);
    try {
      const data = await listAlerts(enabledOnly);
      setAlerts(data);
      return data;
    } catch (err) {
      const message = err instanceof ApiError ? err.message : 'Failed to fetch alerts';
      setError(message);
      throw err;
    } finally {
      setLoading(false);
    }
  }, []);

  const fetchAlert = useCallback(async (id) => {
    setLoading(true);
    setError(null);
    try {
      const data = await getAlert(id);
      setSelectedAlert(data);
      return data;
    } catch (err) {
      const message = err instanceof ApiError ? err.message : 'Failed to fetch alert';
      setError(message);
      throw err;
    } finally {
      setLoading(false);
    }
  }, []);

  const addAlert = useCallback(async (alert) => {
    setLoading(true);
    setError(null);
    try {
      const data = await createAlert(alert);
      setAlerts(prev => [data, ...prev]);
      return data;
    } catch (err) {
      const message = err instanceof ApiError ? err.message : 'Failed to create alert';
      setError(message);
      throw err;
    } finally {
      setLoading(false);
    }
  }, []);

  const editAlert = useCallback(async (id, alert) => {
    setLoading(true);
    setError(null);
    try {
      const data = await updateAlert(id, alert);
      setAlerts(prev => prev.map(a => a.id === id ? data : a));
      if (selectedAlert?.id === id) setSelectedAlert(data);
      return data;
    } catch (err) {
      const message = err instanceof ApiError ? err.message : 'Failed to update alert';
      setError(message);
      throw err;
    } finally {
      setLoading(false);
    }
  }, [selectedAlert]);

  const removeAlert = useCallback(async (id) => {
    setLoading(true);
    setError(null);
    try {
      await deleteAlert(id);
      setAlerts(prev => prev.filter(a => a.id !== id));
      if (selectedAlert?.id === id) setSelectedAlert(null);
    } catch (err) {
      const message = err instanceof ApiError ? err.message : 'Failed to delete alert';
      setError(message);
      throw err;
    } finally {
      setLoading(false);
    }
  }, [selectedAlert]);

  const fetchHistory = useCallback(async (ruleId, limit = 100) => {
    setHistoryLoading(true);
    try {
      const data = await getAlertHistory(ruleId, limit);
      setAlertHistory(data);
      return data;
    } catch (err) {
      const message = err instanceof ApiError ? err.message : 'Failed to fetch history';
      setError(message);
      throw err;
    } finally {
      setHistoryLoading(false);
    }
  }, []);

  const fireAlert = useCallback(async (ruleId) => {
    setLoading(true);
    setError(null);
    try {
      await triggerAlert(ruleId);
    } catch (err) {
      const message = err instanceof ApiError ? err.message : 'Failed to trigger alert';
      setError(message);
      throw err;
    } finally {
      setLoading(false);
    }
  }, []);

  const ackAlert = useCallback(async (historyId, acknowledgedBy) => {
    setLoading(true);
    setError(null);
    try {
      await acknowledgeAlert(historyId, acknowledgedBy);
      setAlertHistory(prev => prev.map(h =>
        h.id === historyId ? { ...h, acknowledged: true, acknowledgedBy } : h
      ));
    } catch (err) {
      const message = err instanceof ApiError ? err.message : 'Failed to acknowledge alert';
      setError(message);
      throw err;
    } finally {
      setLoading(false);
    }
  }, []);

  return {
    alerts,
    loading,
    error,
    selectedAlert,
    alertHistory,
    historyLoading,
    fetchAlerts,
    fetchAlert,
    addAlert,
    editAlert,
    removeAlert,
    fetchHistory,
    fireAlert,
    ackAlert,
    setSelectedAlert,
  };
}