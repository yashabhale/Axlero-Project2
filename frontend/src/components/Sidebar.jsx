import {
  Activity,
  Bell,
  CircleHelp,
  Clock3,
  FileText,
  Layers3,
  Search,
  Settings2,
  ShieldCheck,
} from 'lucide-react'

const primaryNavigation = [
  { label: 'Overview', icon: Layers3 },
  { label: 'Log explorer', icon: Search, active: true },
  { label: 'Live tail', icon: Activity },
  { label: 'Alerts', icon: Bell },
]

const workspaceNavigation = [
  { label: 'Saved searches', icon: FileText },
  { label: 'Dashboards', icon: Layers3 },
  { label: 'Manage sources', icon: Settings2 },
]

function NavigationLink({ item }) {
  const Icon = item.icon

  if (item.active) {
    return (
      <span className="nav-link nav-link-active" aria-current="page">
        <Icon aria-hidden="true" size={17} strokeWidth={1.8} />
        <span>{item.label}</span>
      </span>
    )
  }

  return (
    <button
      className="nav-link"
      type="button"
      disabled
      title={`${item.label} is unavailable in this dashboard`}
    >
      <Icon aria-hidden="true" size={17} strokeWidth={1.8} />
      <span>{item.label}</span>
    </button>
  )
}

export default function Sidebar() {
  return (
    <aside className="sidebar" id="primary-sidebar">
      <div className="brand">
        <span className="brand-mark" aria-hidden="true"><Activity size={19} strokeWidth={2.2} /></span>
        <span className="brand-name">Axlero<span>.</span></span>
      </div>

      <button
        className="workspace-picker"
        type="button"
        disabled
        title="Workspace switching is unavailable"
      >
        <span className="workspace-avatar">A2</span>
        <span className="workspace-copy">
          <span className="workspace-label">PROJECT</span>
          <span className="workspace-name">Axlero Project 2</span>
        </span>
      </button>

      <div className="sidebar-section">
        <div className="sidebar-section-label">OBSERVABILITY</div>
        <nav aria-label="Observability">
          {primaryNavigation.map((item) => <NavigationLink key={item.label} item={item} />)}
        </nav>
      </div>

      <div className="sidebar-section workspace-section">
        <div className="sidebar-section-label">WORKSPACE</div>
        <nav aria-label="Workspace">
          {workspaceNavigation.map((item) => <NavigationLink key={item.label} item={item} />)}
        </nav>
      </div>

      <div className="sidebar-bottom">
        <div className="usage-card">
          <div className="usage-heading"><span>Usage metrics</span><span>Unavailable</span></div>
          <div className="usage-caption">Not provided by the API</div>
        </div>
        <button
          className="nav-link sidebar-help"
          type="button"
          disabled
          title="Help and support are unavailable"
        >
          <CircleHelp aria-hidden="true" size={17} strokeWidth={1.8} />
          <span>Help &amp; support</span>
        </button>
        <div className="profile-button">
          <span className="profile-avatar">A2</span>
          <span className="profile-copy">
            <span className="profile-name">Axlero Project 2</span>
            <span className="profile-email">Log analytics dashboard</span>
          </span>
        </div>
      </div>
      <span className="sidebar-version"><ShieldCheck size={12} /> Project dashboard</span>
      <span className="sidebar-clock"><Clock3 size={12} /> Retention metrics unavailable</span>
    </aside>
  )
}
