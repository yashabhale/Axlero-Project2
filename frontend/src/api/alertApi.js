import { api, ApiError } from './client.js';

export async function listAlerts(enabledOnly = false) {
  return api.get(`/alerts?enabledOnly=${enabledOnly}`);
}

export async function getAlert(id) {
  return api.get(`/alerts/${id}`);
}

export async function createAlert(alert) {
  return api.post('/alerts', alert);
}

export async function updateAlert(id, alert) {
  return api.put(`/alerts/${id}`, alert);
}

export async function deleteAlert(id) {
  return api.delete(`/alerts/${id}`);
}

export async function getAlertHistory(ruleId, limit = 100) {
  return api.get(`/alerts/${ruleId}/history?limit=${limit}`);
}

export async function triggerAlert(ruleId) {
  return api.post(`/alerts/${ruleId}/trigger`);
}

export async function acknowledgeAlert(historyId, acknowledgedBy) {
  return api.post(`/alerts/history/${historyId}/acknowledge`, { acknowledgedBy });
}

export { ApiError };