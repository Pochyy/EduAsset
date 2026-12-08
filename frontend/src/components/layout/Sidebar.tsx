import { NavLink } from 'react-router-dom'
import type { Portal } from '../../types'
import { cn } from '../../lib/utils'
import { useQueueCounts } from '../../data/counts'
import { useAuth } from '../../context/AuthContext'
import { navFor, navForRole } from './nav'

interface SidebarProps {
  portal: Portal
  className?: string
}

export function Sidebar({ portal, className }: SidebarProps) {
  const counts = useQueueCounts()
  const { user } = useAuth()
  const groups = user ? navForRole(portal, user.role) : navFor(portal)

  return (
    <nav
      aria-label="Main menu"
      className={cn('flex flex-col gap-0.5 bg-[linear-gradient(180deg,#FFF7C2_0%,#FFEB70_50%,#FFDF3A_100%)] px-4 pb-7 pt-5', className)}
    >
      {groups.map((group) => (
        <div key={group.label}>
          <div className="px-3 pb-1.5 pt-4 text-[11px] font-semibold uppercase tracking-[0.1em] text-warm-muted">
            {group.label}
          </div>
          <div className="flex flex-col gap-0.5">
            {group.items.map((item) => {
              const Icon = item.icon
              const count = item.countKey ? counts[item.countKey] : item.count
              return (
                <NavLink
                  key={item.to}
                  to={item.to}
                  className={({ isActive }) =>
                    cn(
                      'flex min-h-11 items-center gap-3 rounded-field px-3 text-sm transition-colors',
                      isActive
                        ? 'bg-white font-bold text-rust shadow-[inset_4px_0_0_#B45309,0_1px_4px_rgba(150,110,0,0.25)]'
                        : 'font-medium text-[#3B2E00] hover:bg-white/60',
                    )
                  }
                >
                  {({ isActive }) => (
                    <>
                      <Icon
                        className={cn('h-5 w-5 shrink-0', isActive ? 'text-rust' : 'text-[#5A4400]')}
                        aria-hidden="true"
                      />
                      <span className="flex-1">{item.label}</span>
                      {count ? (
                        <span className="min-w-[22px] rounded-full bg-amber px-[7px] py-0.5 text-center text-[11px] font-bold leading-tight tabular-nums text-on-amber">
                          {count}
                        </span>
                      ) : null}
                    </>
                  )}
                </NavLink>
              )
            })}
          </div>
        </div>
      ))}
    </nav>
  )
}
