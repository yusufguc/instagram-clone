import { describe, expect, it } from 'vitest'
import { pathToReturnTo } from './returnTo'

describe('pathToReturnTo', () => {
  it('is the feed when the user was not sent away from anywhere', () => {
    expect(pathToReturnTo(null)).toBe('/')
    expect(pathToReturnTo(undefined)).toBe('/')
    expect(pathToReturnTo({})).toBe('/')
    expect(pathToReturnTo('nonsense')).toBe('/')
  })

  it('is the page the user was sent away from, with its query and hash', () => {
    expect(pathToReturnTo({ from: { pathname: '/kesfet' } })).toBe('/kesfet')
    expect(pathToReturnTo({ from: { pathname: '/ara', search: '?q=ayse' } })).toBe('/ara?q=ayse')
    expect(pathToReturnTo({ from: { pathname: '/gonderi/5', search: '', hash: '#yorumlar' } })).toBe('/gonderi/5#yorumlar')
    expect(pathToReturnTo({ from: { pathname: '/ara', search: '?q=a', hash: '#x' } })).toBe('/ara?q=a#x')
  })
})
