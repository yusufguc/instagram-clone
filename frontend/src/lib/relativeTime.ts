const formatter = new Intl.RelativeTimeFormat('tr', { numeric: 'auto' })

const MINUTE = 60
const HOUR = 60 * MINUTE
const DAY = 24 * HOUR

// "şimdi", "5 dakika önce", "3 saat önce", "dün", then a plain date. A timestamp
// slightly in the future (the server's clock ahead of the browser's) has a negative
// age, so it falls into the first branch and counts as now.
export function formatRelativeTime(iso: string, now: number = Date.now()): string {
  const date = new Date(iso)
  const seconds = Math.round((date.getTime() - now) / 1000)
  const age = -seconds

  if (age < 45) return formatter.format(0, 'second')
  if (age < 45 * MINUTE) return formatter.format(Math.round(seconds / MINUTE), 'minute')
  if (age < 22 * HOUR) return formatter.format(Math.round(seconds / HOUR), 'hour')
  if (age < 7 * DAY) return formatter.format(Math.round(seconds / DAY), 'day')

  const sameYear = date.getFullYear() === new Date(now).getFullYear()
  return date.toLocaleDateString('tr-TR', { day: 'numeric', month: 'long', ...(sameYear ? {} : { year: 'numeric' }) })
}
