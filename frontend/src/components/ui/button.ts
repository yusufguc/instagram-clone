const base =
  'inline-flex items-center justify-center gap-2 disabled:opacity-50 disabled:cursor-not-allowed focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-accent'

const variants = {
  primary: 'bg-accent text-accent-ink font-semibold hover:opacity-90',
  secondary: 'border border-line bg-surface text-ink font-medium hover:bg-subtle',
  ghost: 'text-muted hover:bg-subtle hover:text-ink',
  danger: 'border border-danger/40 text-danger hover:bg-danger/10',
  // The confirm step of a destructive action, inside an already danger-tinted panel.
  dangerSolid: 'bg-danger text-accent-ink font-semibold hover:opacity-90',
}

const sizes = {
  sm: 'h-8 px-3 text-sm rounded-lg',
  md: 'h-10 px-4 text-sm rounded-lg',
}

type ButtonStyle = { variant?: keyof typeof variants; size?: keyof typeof sizes }

// A class string rather than a component so it works on both <button> and <Link>.
export function buttonClass({ variant = 'primary', size = 'md' }: ButtonStyle = {}) {
  return `${base} ${variants[variant]} ${sizes[size]}`
}
