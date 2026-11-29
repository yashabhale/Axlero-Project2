import { useState, useEffect } from 'react';
import {
  Bell, Plus, Edit, Trash2, Play, Check, X, AlertTriangle,
  Clock, Zap, ExternalLink, Mail, ChevronDown, ChevronUp,
  Loader2, Eye, EyeOff
} from 'lucide-react';
import { useAlerts } from '../hooks/useAlerts.js';
import AlertRuleForm from '../components/AlertRuleForm.jsx';
import AlertHistoryTable from '../components/AlertHistoryTable.jsx';

const LEVEL_COLORS = {
  ERROR: 'bg-red-500/20 text-red-400 border-red-500/30',
  WARN: 'bg-amber-500/20 text-amber-400 border-amber-500/30',
  INFO: 'bg-blue-500/20 text-blue-400 border-blue-500/30',
  DEBUG: 'bg-gray-500/20 text-gray-400 border-gray-500/30',
};

export default function AlertsPage() {
  const {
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
  } = useAlerts();

  const [showForm, setShowForm] = useState(false);
  const [editingAlert, setEditingAlert] = useState(null);
  const [showHistory, setShowHistory] = useState(false);
  const [historyRuleId, setHistoryRuleId] = useState(null);

  useEffect(() => {
    fetchAlerts();
  }, [fetchAlerts]);

  const handleCreate = async (alertData) => {
    await addAlert(alertData);
    setShowForm(false);
    setEditingAlert(null);
  };

  const handleEdit = async (alert) => {
    setEditingAlert(alert);
    setShowForm(true);
  };

  const handleUpdate = async (alertData) => {
    await editAlert(editingAlert.id, alertData);
    setShowForm(false);
    setEditingAlert(null);
  };

  const handleDelete = async (id) => {
    if (window.confirm('Delete this alert rule?')) {
      await removeAlert(id);
    }
  };

  const handleTrigger = async (id) => {
    await fireAlert(id);
    alert(`Alert triggered manually`);
  };

  const handleViewHistory = async (ruleId) => {
    setHistoryRuleId(ruleId);
    setShowHistory(true);
    await fetchHistory(ruleId);
  };

  const handleAcknowledge = async (historyId) => {
    const user = prompt('Enter your name/ID for acknowledgment:');
    if (user) {
      await ackAlert(historyId, user);
    }
  };

  const formatTime = (ms) => {
    if (!ms) return '—';
    return new Date(ms).toLocaleString();
  };

  const formatRelativeTime = (ms) => {
    if (!ms) return '—';
    const seconds = Math.max(0, Math.floor((Date.now() - ms) / 1000));
    if (seconds < 60) return `${seconds}s ago`;
    if (seconds < 3600) return `${Math.floor(seconds / 60)}m ago`;
    if (seconds < 86400) return `${Math.floor(seconds / 3600)}h ago`;
    return `${Math.floor(seconds / 86400)}d ago`;
  };

  if (loading && alerts.length === 0) {
    return (
      <div className="flex items-center justify-center h-64">
        <Loader2 className="w-8 h-8 animate-spin text-violet-400" />
      </div>
    );
  }

  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-semibold text-white">Alert Rules</h1>
          <p className="text-gray-400 mt-1">Configure automated log monitoring and notifications</p>
        </div>
        <button
          onClick={() => { setEditingAlert(null); setShowForm(true); }}
          className="btn-primary flex items-center gap-2"
        >
          <Plus size={18} /> Create Alert Rule
        </button>
      </div>

      {/* Error Toast */}
      {error && (
        <div className="bg-red-500/20 border border-red-500/30 text-red-300 px-4 py-3 rounded-lg flex items-center justify-between">
          <span>{error}</span>
          <button onClick={() => setError(null)} className="text-red-400 hover:text-red-300">✕</button>
        </div>
      )}

      {/* Alert Rules Table */}
      <div className="bg-gray-900/50 border border-gray-700 rounded-xl overflow-hidden">
        <table className="w-full">
          <thead className="bg-gray-800/50 border-b border-gray-700">
            <tr>
              <th className="px-4 py-3 text-left text-xs font-medium text-gray-400 uppercase tracking-wider">Rule</th>
              <th className="px-4 py-3 text-left text-xs font-medium text-gray-400 uppercase tracking-wider">Query</th>
              <th className="px-4 py-3 text-left text-xs font-medium text-gray-400 uppercase tracking-wider">Threshold</th>
              <th className="px-4 py-3 text-left text-xs font-medium text-gray-400 uppercase tracking-wider">Window</th>
              <th className="px-4 py-3 text-left text-xs font-medium text-gray-400 uppercase tracking-wider">Schedule</th>
              <th className="px-4 py-3 text-left text-xs font-medium text-gray-400 uppercase tracking-wider">Notifications</th>
              <th className="px-4 py-3 text-left text-xs font-medium text-gray-400 uppercase tracking-wider">Status</th>
              <th className="px-4 py-3 text-right text-xs font-medium text-gray-400 uppercase tracking-wider">Actions</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-gray-700">
            {alerts.length === 0 ? (
              <tr>
                <td colSpan={8} className="px-4 py-12 text-center text-gray-500">
                  <Bell className="w-12 h-12 mx-auto mb-3 opacity-30" />
                  <p>No alert rules configured</p>
                  <p className="text-sm mt-1">Create your first alert rule to get started</p>
                </td>
              </tr>
            ) : (
              alerts.map((alert) => (
                <tr key={alert.id} className="hover:bg-gray-800/50 transition-colors">
                  <td className="px-4 py-4">
                    <div className="font-medium text-white">{alert.name}</div>
                    <div className="text-xs text-gray-500 font-mono">{alert.id.slice(0, 8)}...</div>
                  </td>
                  <td className="px-4 py-4">
                    <code className="text-gray-300 text-sm bg-gray-800 px-2 py-1 rounded">{alert.query}</code>
                  </td>
                  <td className="px-4 py-4">
                    <span className="font-mono text-white">{alert.thresholdCount}</span>
                    <span className="text-gray-500 text-xs ml-1">events</span>
                  </td>
                  <td className="px-4 py-4">
                    <span className="text-gray-300">{alert.windowMinutes} min</span>
                  </td>
                  <td className="px-4 py-4">
                    <span className="text-gray-300">{alert.scheduleSeconds}s</span>
                  </td>
                  <td className="px-4 py-4">
                    <div className="flex items-center gap-2">
                      {alert.webhookUrl && (
                        <span className="flex items-center gap-1 text-xs text-green-400" title="Webhook configured">
                          <Zap size={12} /> Webhook
                        </span>
                      )}
                      {alert.emailRecipients && (
                        <span className="flex items-center gap-1 text-xs text-blue-400" title="Email configured">
                          <Mail size={12} /> Email
                        </span>
                      )}
                      {!alert.webhookUrl && !alert.emailRecipients && (
                        <span className="text-xs text-gray-500">None</span>
                      )}
                    </div>
                  </td>
                  <td className="px-4 py-4">
                    <span className={`inline-flex items-center px-2.5 py-0.5 rounded-full text-xs font-medium ${
                      alert.enabled
                        ? 'bg-green-500/20 text-green-400 border border-green-500/30'
                        : 'bg-gray-500/20 text-gray-400 border border-gray-500/30'
                    }`}>
                      {alert.enabled ? 'Active' : 'Disabled'}
                    </span>
                  </td>
                  <td className="px-4 py-4 text-right">
                    <div className="flex items-center justify-end gap-2">
                      <button
                        onClick={() => handleTrigger(alert.id)}
                        disabled={loading}
                        className="btn-ghost text-green-400 hover:bg-green-500/10 p-2"
                        title="Trigger manually"
                      >
                        <Play size={16} />
                      </button>
                      <button
                        onClick={() => handleViewHistory(alert.id)}
                        className="btn-ghost text-blue-400 hover:bg-blue-500/10 p-2"
                        title="View history"
                      >
                        <Clock size={16} />
                      </button>
                      <button
                        onClick={() => handleEdit(alert)}
                        className="btn-ghost text-violet-400 hover:bg-violet-500/10 p-2"
                        title="Edit"
                      >
                        <Edit size={16} />
                      </button>
                      <button
                        onClick={() => handleDelete(alert.id)}
                        disabled={loading}
                        className="btn-ghost text-red-400 hover:bg-red-500/10 p-2"
                        title="Delete"
                      >
                        <Trash2 size={16} />
                      </button>
                    </div>
                  </td>
                </tr>
              ))
            )}
          </tbody>
        </table>
      </div>

      {/* Create/Edit Modal */}
      {showForm && (
        <div className="fixed inset-0 bg-black/60 flex items-center justify-center z-50 p-4">
          <div className="bg-gray-900 border border-gray-700 rounded-xl w-full max-w-3xl max-h-[90vh] overflow-y-auto">
            <AlertRuleForm
              initialData={editingAlert}
              onSubmit={editingAlert ? handleUpdate : handleCreate}
              onCancel={() => { setShowForm(false); setEditingAlert(null); }}
            />
          </div>
        </div>
      )}

      {/* History Modal */}
      {showHistory && (
        <div className="fixed inset-0 bg-black/60 flex items-center justify-center z-50 p-4">
          <div className="bg-gray-900 border border-gray-700 rounded-xl w-full max-w-4xl max-h-[90vh] overflow-y-auto">
            <div className="p-4 border-b border-gray-700 flex items-center justify-between">
              <h2 className="text-lg font-semibold">Alert History</h2>
              <button onClick={() => setShowHistory(false)} className="btn-ghost p-2">✕</button>
            </div>
            <AlertHistoryTable
              history={alertHistory}
              loading={historyLoading}
              onAcknowledge={handleAcknowledge}
            />
          </div>
        </div>
      )}
    </div>
  );
}