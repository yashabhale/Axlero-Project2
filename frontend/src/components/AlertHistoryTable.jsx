import { Check, AlertTriangle, Clock, Loader2 } from 'lucide-react';

export default function AlertHistoryTable({ history, loading, onAcknowledge }) {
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

  const parseSampleLogs = (json) => {
    try {
      return JSON.parse(json || '[]');
    } catch {
      return [];
    }
  };

  if (loading) {
    return (
      <div className="p-8 text-center">
        <Loader2 className="w-8 h-8 animate-spin text-violet-400 mx-auto mb-2" />
        <p className="text-gray-400">Loading history...</p>
      </div>
    );
  }

  if (history.length === 0) {
    return (
      <div className="p-8 text-center">
        <Clock className="w-12 h-12 mx-auto mb-3 opacity-30 text-gray-500" />
        <p className="text-gray-400">No alert history for this rule</p>
      </div>
    );
  }

  return (
    <div className="p-4">
      <div className="overflow-x-auto">
        <table className="w-full">
          <thead className="bg-gray-800/50 border-b border-gray-700">
            <tr>
              <th className="px-4 py-3 text-left text-xs font-medium text-gray-400 uppercase tracking-wider">Fired At</th>
              <th className="px-4 py-3 text-left text-xs font-medium text-gray-400 uppercase tracking-wider">Count</th>
              <th className="px-4 py-3 text-left text-xs font-medium text-gray-400 uppercase tracking-wider">Threshold</th>
              <th className="px-4 py-3 text-left text-xs font-medium text-gray-400 uppercase tracking-wider">Window</th>
              <th className="px-4 py-3 text-left text-xs font-medium text-gray-400 uppercase tracking-wider">Status</th>
              <th className="px-4 py-3 text-left text-xs font-medium text-gray-400 uppercase tracking-wider">Samples</th>
              <th className="px-4 py-3 text-right text-xs font-medium text-gray-400 uppercase tracking-wider">Actions</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-gray-700">
            {history.map((entry) => {
              const samples = parseSampleLogs(entry.sampleLogsJson);
              return (
                <tr key={entry.id} className="hover:bg-gray-800/50">
                  <td className="px-4 py-3">
                    <div className="text-white font-mono text-sm">{formatTime(entry.firedAtMs)}</div>
                    <div className="text-xs text-gray-500">{formatRelativeTime(entry.firedAtMs)}</div>
                  </td>
                  <td className="px-4 py-3">
                    <span className="font-mono text-lg font-semibold text-red-400">{entry.actualCount}</span>
                  </td>
                  <td className="px-4 py-3">
                    <span className="font-mono text-gray-400">{entry.thresholdCount}</span>
                  </td>
                  <td className="px-4 py-3 text-gray-300 text-sm">
                    {new Date(entry.windowStartMs).toLocaleTimeString()} - {new Date(entry.windowEndMs).toLocaleTimeString()}
                  </td>
                  <td className="px-4 py-3">
                    <span className={`inline-flex items-center px-2.5 py-0.5 rounded-full text-xs font-medium ${
                      entry.acknowledged
                        ? 'bg-green-500/20 text-green-400 border border-green-500/30'
                        : 'bg-red-500/20 text-red-400 border border-red-500/30'
                    }`}>
                      {entry.acknowledged ? (
                        <>
                          <Check size={12} className="mr-1" /> Acknowledged
                        </>
                      ) : (
                        <>
                          <AlertTriangle size={12} className="mr-1" /> Firing
                        </>
                      )}
                    </span>
                    {entry.acknowledged && (
                      <div className="text-xs text-gray-500 mt-1">
                        by {entry.acknowledgedBy} at {formatTime(entry.acknowledgedAtMs)}
                      </div>
                    )}
                  </td>
                  <td className="px-4 py-3">
                    <div className="flex flex-wrap gap-1 max-w-xs">
                      {samples.slice(0, 3).map((sample, i) => (
                        <span key={i} className="px-2 py-0.5 bg-gray-800 rounded text-xs text-gray-300 font-mono truncate max-w-[120px] block"
                              title={`${sample.service}: ${sample.message}`}>
                          {sample.service}: {sample.message.slice(0, 30)}...
                        </span>
                      ))}
                      {samples.length > 3 && (
                        <span className="px-2 py-0.5 bg-gray-800 rounded text-xs text-gray-500">
                          +{samples.length - 3} more
                        </span>
                      )}
                    </div>
                  </td>
                  <td className="px-4 py-3 text-right">
                    {!entry.acknowledged && (
                      <button
                        onClick={() => onAcknowledge(entry.id)}
                        className="btn-ghost text-green-400 hover:bg-green-500/10 px-3 py-1 text-sm flex items-center gap-1"
                      >
                        <Check size={14} /> Acknowledge
                      </button>
                    )}
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
    </div>
  );
}