import { useState, useEffect } from 'react';
import { X, Save, Loader2 } from 'lucide-react';

const QUICK_QUERIES = [
  { label: 'All Errors', query: 'level:ERROR' },
  { label: 'Service Errors', query: 'level:ERROR AND service:billing-api' },
  { label: 'Slow Requests', query: 'response_time:>1000' },
  { label: 'High Error Rate', query: 'level:ERROR AND response_time:>500' },
];

export default function AlertRuleForm({ initialData, onSubmit, onCancel }) {
  const [formData, setFormData] = useState({
    name: '',
    query: '',
    thresholdCount: 10,
    windowMinutes: 5,
    scheduleSeconds: 60,
    cooldownMinutes: 5,
    enabled: true,
    webhookUrl: '',
    emailRecipients: '',
  });
  const [errors, setErrors] = useState({});
  const [submitting, setSubmitting] = useState(false);

  useEffect(() => {
    if (initialData) {
      setFormData({
        name: initialData.name || '',
        query: initialData.query || '',
        thresholdCount: initialData.thresholdCount || 10,
        windowMinutes: initialData.windowMinutes || 5,
        scheduleSeconds: initialData.scheduleSeconds || 60,
        cooldownMinutes: initialData.cooldownMinutes || 5,
        enabled: initialData.enabled !== false,
        webhookUrl: initialData.webhookUrl || '',
        emailRecipients: initialData.emailRecipients || '',
      });
    } else {
      setFormData({
        name: '',
        query: '',
        thresholdCount: 10,
        windowMinutes: 5,
        scheduleSeconds: 60,
        cooldownMinutes: 5,
        enabled: true,
        webhookUrl: '',
        emailRecipients: '',
      });
    }
    setErrors({});
  }, [initialData]);

  const validate = () => {
    const newErrors = {};
    if (!formData.name.trim()) newErrors.name = 'Name is required';
    if (!formData.query.trim()) newErrors.query = 'Query is required';
    if (formData.thresholdCount < 1) newErrors.thresholdCount = 'Must be at least 1';
    if (formData.windowMinutes < 1) newErrors.windowMinutes = 'Must be at least 1 minute';
    if (formData.scheduleSeconds < 10) newErrors.scheduleSeconds = 'Must be at least 10 seconds';
    if (formData.cooldownMinutes < 0) newErrors.cooldownMinutes = 'Must be 0 or greater';
    if (formData.webhookUrl && !isValidUrl(formData.webhookUrl)) newErrors.webhookUrl = 'Invalid URL';
    if (formData.emailRecipients && !isValidEmails(formData.emailRecipients)) newErrors.emailRecipients = 'Invalid email format (comma-separated)';
    setErrors(newErrors);
    return Object.keys(newErrors).length === 0;
  };

  const isValidUrl = (url) => {
    try { new URL(url); return true; } catch { return false; }
  };

  const isValidEmails = (emails) => {
    return emails.split(',').every(e => e.trim().match(/^[^\s@]+@[^\s@]+\.[^\s@]+$/));
  };

  const handleChange = (field, value) => {
    setFormData(prev => ({ ...prev, [field]: value }));
    if (errors[field]) setErrors(prev => ({ ...prev, [field]: null }));
  };

  const handleSubmit = (e) => {
    e.preventDefault();
    if (!validate()) return;
    setSubmitting(true);
    onSubmit(formData).finally(() => setSubmitting(false));
  };

  return (
    <form onSubmit={handleSubmit} className="p-6 space-y-6">
      <div className="flex items-center justify-between border-b border-gray-700 pb-4">
        <h2 className="text-xl font-semibold">{initialData ? 'Edit Alert Rule' : 'Create Alert Rule'}</h2>
        <button type="button" onClick={onCancel} className="btn-ghost p-2" aria-label="Close">
          <X size={20} />
        </button>
      </div>

      {/* Basic Info */}
      <div className="space-y-4">
        <h3 className="text-sm font-medium text-gray-400 uppercase tracking-wider">Basic Information</h3>
        <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
          <div>
            <label className="block text-sm font-medium text-gray-300 mb-1">Rule Name *</label>
            <input
              type="text"
              value={formData.name}
              onChange={(e) => handleChange('name', e.target.value)}
              className={`w-full input-field ${errors.name ? 'border-red-500' : ''}`}
              placeholder="e.g., Billing API Error Spike"
            />
            {errors.name && <p className="text-red-400 text-sm mt-1">{errors.name}</p>}
          </div>
          <div>
            <label className="block text-sm font-medium text-gray-300 mb-1">Status</label>
            <div className="flex items-center gap-3">
              <label className="flex items-center gap-2 cursor-pointer">
                <input
                  type="checkbox"
                  checked={formData.enabled}
                  onChange={(e) => handleChange('enabled', e.target.checked)}
                  className="w-4 h-4 rounded border-gray-600 text-violet-500 focus:ring-violet-500"
                />
                <span className="text-sm text-gray-300">Enabled</span>
              </label>
            </div>
          </div>
        </div>
      </div>

      {/* Query Configuration */}
      <div className="space-y-4 border-t border-gray-700 pt-4">
        <h3 className="text-sm font-medium text-gray-400 uppercase tracking-wider">Query & Threshold</h3>
        <div>
          <label className="block text-sm font-medium text-gray-300 mb-1">LQL Query *</label>
          <textarea
            value={formData.query}
            onChange={(e) => handleChange('query', e.target.value)}
            rows={3}
            className={`w-full input-field font-mono text-sm ${errors.query ? 'border-red-500' : ''}`}
            placeholder="level:ERROR AND service:billing-api AND response_time:>1000"
          />
          {errors.query && <p className="text-red-400 text-sm mt-1">{errors.query}</p>}
        </div>

        {/* Quick Query Buttons */}
        <div className="flex flex-wrap gap-2">
          {QUICK_QUERIES.map((q) => (
            <button
              type="button"
              key={q.query}
              onClick={() => handleChange('query', q.query)}
              className="btn-ghost text-xs px-3 py-1"
            >
              {q.label}
            </button>
          ))}
        </div>

        <div className="grid grid-cols-1 md:grid-cols-4 gap-4">
          <div>
            <label className="block text-sm font-medium text-gray-300 mb-1">Threshold Count *</label>
            <input
              type="number"
              min="1"
              value={formData.thresholdCount}
              onChange={(e) => handleChange('thresholdCount', parseInt(e.target.value) || 0)}
              className={`w-full input-field ${errors.thresholdCount ? 'border-red-500' : ''}`}
            />
            {errors.thresholdCount && <p className="text-red-400 text-sm mt-1">{errors.thresholdCount}</p>}
          </div>
          <div>
            <label className="block text-sm font-medium text-gray-300 mb-1">Time Window (min) *</label>
            <input
              type="number"
              min="1"
              value={formData.windowMinutes}
              onChange={(e) => handleChange('windowMinutes', parseInt(e.target.value) || 0)}
              className={`w-full input-field ${errors.windowMinutes ? 'border-red-500' : ''}`}
            />
            {errors.windowMinutes && <p className="text-red-400 text-sm mt-1">{errors.windowMinutes}</p>}
          </div>
          <div>
            <label className="block text-sm font-medium text-gray-300 mb-1">Check Interval (sec) *</label>
            <input
              type="number"
              min="10"
              value={formData.scheduleSeconds}
              onChange={(e) => handleChange('scheduleSeconds', parseInt(e.target.value) || 0)}
              className={`w-full input-field ${errors.scheduleSeconds ? 'border-red-500' : ''}`}
            />
            {errors.scheduleSeconds && <p className="text-red-400 text-sm mt-1">{errors.scheduleSeconds}</p>}
          </div>
          <div>
            <label className="block text-sm font-medium text-gray-300 mb-1">Cooldown (min)</label>
            <input
              type="number"
              min="0"
              value={formData.cooldownMinutes}
              onChange={(e) => handleChange('cooldownMinutes', parseInt(e.target.value) || 0)}
              className={`w-full input-field ${errors.cooldownMinutes ? 'border-red-500' : ''}`}
            />
            {errors.cooldownMinutes && <p className="text-red-400 text-sm mt-1">{errors.cooldownMinutes}</p>}
          </div>
        </div>
      </div>

      {/* Notifications */}
      <div className="space-y-4 border-t border-gray-700 pt-4">
        <h3 className="text-sm font-medium text-gray-400 uppercase tracking-wider">Notifications (Optional)</h3>
        <div>
          <label className="block text-sm font-medium text-gray-300 mb-1">Webhook URL</label>
          <input
            type="url"
            value={formData.webhookUrl}
            onChange={(e) => handleChange('webhookUrl', e.target.value)}
            className={`w-full input-field ${errors.webhookUrl ? 'border-red-500' : ''}`}
            placeholder="https://hooks.slack.com/services/... or custom endpoint"
          />
          {errors.webhookUrl && <p className="text-red-400 text-sm mt-1">{errors.webhookUrl}</p>}
          <p className="text-xs text-gray-500 mt-1">POST JSON payload with alert details</p>
        </div>
        <div>
          <label className="block text-sm font-medium text-gray-300 mb-1">Email Recipients</label>
          <input
            type="text"
            value={formData.emailRecipients}
            onChange={(e) => handleChange('emailRecipients', e.target.value)}
            className={`w-full input-field ${errors.emailRecipients ? 'border-red-500' : ''}`}
            placeholder="team@example.com, oncall@example.com"
          />
          {errors.emailRecipients && <p className="text-red-400 text-sm mt-1">{errors.emailRecipients}</p>}
          <p className="text-xs text-gray-500 mt-1">Comma-separated email addresses</p>
        </div>
      </div>

      {/* Actions */}
      <div className="flex justify-end gap-3 border-t border-gray-700 pt-4">
        <button type="button" onClick={onCancel} className="btn-secondary">
          Cancel
        </button>
        <button type="submit" disabled={submitting} className="btn-primary flex items-center gap-2">
          {submitting ? <Loader2 className="w-4 h-4 animate-spin" /> : <Save size={16} />}
          {initialData ? 'Update Rule' : 'Create Rule'}
        </button>
      </div>
    </form>
  );
}