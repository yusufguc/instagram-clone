import { describe, expect, it } from 'vitest'
import { formatRelativeTime } from './relativeTime'

const now = new Date('2026-06-15T12:00:00Z').getTime()
const ago = (seconds: number) => new Date(now - seconds * 1000).toISOString()

describe('formatRelativeTime', () => {
  it('says "şimdi" for the first moments', () => {
    expect(formatRelativeTime(ago(10), now)).toBe('şimdi')
  })

  it('counts minutes, hours and days in Turkish', () => {
    expect(formatRelativeTime(ago(5 * 60), now)).toBe('5 dakika önce')
    expect(formatRelativeTime(ago(3 * 3600), now)).toBe('3 saat önce')
    expect(formatRelativeTime(ago(30 * 3600), now)).toBe('dün')
    expect(formatRelativeTime(ago(3 * 86400), now)).toBe('3 gün önce')
  })

  it('switches to a date after a week, with the year only when it is not this year', () => {
    expect(formatRelativeTime(ago(10 * 86400), now)).toContain('Haziran')
    expect(formatRelativeTime(ago(10 * 86400), now)).not.toContain('2026')
    expect(formatRelativeTime(ago(400 * 86400), now)).toContain('2025')
  })

  it('treats a timestamp in the future as now instead of "X minutes from now"', () => {
    expect(formatRelativeTime(new Date(now + 10 * 60_000).toISOString(), now)).toBe('şimdi')
  })
})
