import type { ReactNode } from 'react'
import { Link } from 'react-router-dom'
import { cn } from '../../lib/utils'

export interface Crumb {
  label: string
  href?: string
}

interface PageHeaderProps {
  breadcrumbs: Crumb[]
  /** Module label shown above the title, rendered uppercase. */
  eyebrow?: string
  title: string
  description?: string
  actions?: ReactNode
  className?: string
}

export function PageHeader({
  breadcrumbs,
  eyebrow,
  title,
  description,
  actions,
  className,
}: PageHeaderProps) {
  return (
    <header className={cn('flex flex-col gap-3', className)}>
      <nav aria-label="Breadcrumb" className="flex flex-wrap items-center gap-1.5 text-[13px]">
        {breadcrumbs.map((crumb, index) => {
          const tone = index === 0 ? 'text-muted' : 'text-ink'
          return (
            <span key={`${crumb.label}-${index}`} className="inline-flex items-center gap-1.5">
              {index > 0 ? (
                <span aria-hidden="true" className="text-muted">
                  /
                </span>
              ) : null}
              {crumb.href ? (
                <Link to={crumb.href} className={cn(tone, 'transition-colors hover:text-rust')}>
                  {crumb.label}
                </Link>
              ) : (
                <span
                  className={cn(tone, index === breadcrumbs.length - 1 && index > 0 && 'font-medium')}
                >
                  {crumb.label}
                </span>
              )}
            </span>
          )
        })}
      </nav>

      <div className="flex flex-wrap items-end justify-between gap-4">
        <div className="flex min-w-0 flex-col gap-1.5">
          {eyebrow ? <p className="ea-eyebrow">{eyebrow}</p> : null}
          <h1 className="text-[clamp(22px,2.4vw,28px)] font-bold leading-tight tracking-[-0.02em] text-ink">
            {title}
          </h1>
          {description ? (
            <p className="max-w-3xl text-[13px] leading-relaxed text-muted">{description}</p>
          ) : null}
        </div>
        {actions ? <div className="flex flex-wrap items-center gap-2">{actions}</div> : null}
      </div>
    </header>
  )
}
