import { cn } from '../../lib/utils'

interface LogoProps {
  size?: number
  subtitle?: string
  subtitleClassName?: string
  hero?: boolean
  className?: string
}

// Gold tile with the "E" bars and QR dots in rust-deep (WildCat theme).
const TILE = '#FFC20E'
const MARK = '#9A4500'

export function Logo({ size = 40, subtitle, subtitleClassName, hero = false, className }: LogoProps) {
  return (
    <span className={cn('inline-flex items-center gap-3', className)}>
      <svg
        width={size}
        height={size}
        viewBox="0 0 120 120"
        role="img"
        aria-label="EduAsset"
        className="shrink-0"
      >
        <rect x="2" y="2" width="116" height="116" rx="28" fill={TILE} />
        <rect x="28" y="30" width="14" height="60" rx="3" fill={MARK} />
        <rect x="28" y="30" width="44" height="13" rx="3" fill={MARK} />
        <rect x="28" y="53.5" width="34" height="13" rx="3" fill={MARK} />
        <rect x="28" y="77" width="44" height="13" rx="3" fill={MARK} />
        <rect
          x="80.5"
          y="31.5"
          width="13"
          height="13"
          rx="2"
          fill="none"
          stroke={MARK}
          strokeWidth="3"
        />
        <rect x="84.5" y="35.5" width="5" height="5" rx="1" fill={MARK} />
        <rect x="80" y="54" width="6" height="6" rx="1" fill={MARK} />
        <rect x="88" y="62" width="6" height="6" rx="1" fill={MARK} />
        <rect x="80" y="70" width="6" height="6" rx="1" fill={MARK} />
        <rect x="88" y="78" width="6" height="6" rx="1" fill={MARK} />
        <rect x="80" y="84" width="6" height="6" rx="1" fill={MARK} />
      </svg>
      <span className="flex min-w-0 flex-col gap-1">
        <span
          className={cn(
            'font-extrabold leading-none tracking-[-0.03em]',
            hero ? 'text-[40px]' : 'text-[22px]',
          )}
        >
          <span className="text-ink">Edu</span>
          <span className="text-amber-press">Asset</span>
        </span>
        {subtitle ? (
          <span
            className={cn(
              'leading-tight',
              hero
                ? 'text-xs font-semibold uppercase tracking-[0.14em] text-rust-deep'
                : 'text-xs font-medium text-warm-muted',
              subtitleClassName,
            )}
          >
            {subtitle}
          </span>
        ) : null}
      </span>
    </span>
  )
}
