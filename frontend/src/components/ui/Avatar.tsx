// Soft hues that stay legible with white initials in both themes.
const AVATAR_HUES = [262, 330, 200, 160, 24, 350]

function avatarColor(userId: number | string) {
  const n = Number(userId)
  const hue = AVATAR_HUES[(Number.isFinite(n) ? Math.abs(n) : String(userId).length) % AVATAR_HUES.length]
  return `hsl(${hue} 55% 45%)`
}

const SIZES = {
  xs: 'size-6 text-xs',
  sm: 'size-8 text-sm',
  md: 'size-10 text-base',
  lg: 'size-20 text-3xl',
}

type AvatarProps = { name: string; id: number | string; size?: keyof typeof SIZES }

// Decorative: the name is always rendered next to it.
export function Avatar({ name, id, size = 'sm' }: AvatarProps) {
  return (
    <span aria-hidden="true" style={{ backgroundColor: avatarColor(id) }}
      className={`flex shrink-0 items-center justify-center rounded-full font-bold text-white ${SIZES[size]}`}>
      {name.charAt(0).toUpperCase()}
    </span>
  )
}
