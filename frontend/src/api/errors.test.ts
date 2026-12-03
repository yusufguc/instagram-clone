import { describe, expect, it } from 'vitest'
import { toApiError } from './errors'

describe('toApiError', () => {
  it('turns a 400 with field messages into per-field errors', () => {
    const error = toApiError(400, { username: 'çok kısa', email: 'geçersiz' })

    expect(error.fieldErrors).toEqual({ username: 'çok kısa', email: 'geçersiz' })
    expect(error.message).toBe('İşaretli alanları düzeltip tekrar dene.')
  })

  it('does not mistake a 400 { error } body for field errors', () => {
    const error = toApiError(400, { error: 'caption must not be blank' })

    expect(error.fieldErrors).toEqual({})
    expect(error.message).toBe('Bir şeyler ters gitti. Lütfen tekrar dene.')
  })

  it("never shows the API's English error text to the user", () => {
    expect(toApiError(409, { error: 'email already registered: a@b.co' }).message).toBe('Bu işlem şu an yapılamıyor.')
    expect(toApiError(404, { error: 'post not found: 3' }).message).toBe('Aradığın şey bulunamadı.')
  })

  it('keeps the API error text for code that must tell two failures of one status apart, but not as the message', () => {
    const taken = toApiError(409, { error: 'username already taken: alice' })

    expect(taken.serverError).toBe('username already taken: alice')
    expect(taken.message).toBe('Bu işlem şu an yapılamıyor.')
    expect(toApiError(409, null).serverError).toBeUndefined()
    expect(toApiError(400, { username: 'çok kısa' }).serverError).toBeUndefined()
    expect(toApiError(500, { error: 42 }).serverError).toBeUndefined()
  })

  it('tells someone who has tried too often to wait, in Turkish', () => {
    expect(toApiError(429, { error: 'too many failed sign-ins, try again later' }).message)
      .toBe('Çok fazla deneme yaptın. Biraz bekleyip tekrar dene.')
  })

  it('has a message for statuses it does not know, and for odd bodies', () => {
    const fallback = 'Bir şeyler ters gitti. Lütfen tekrar dene.'

    expect(toApiError(500, null).message).toBe(fallback)
    expect(toApiError(503, 'plain text').message).toBe(fallback)
    expect(toApiError(400, ['not', 'a', 'map']).message).toBe(fallback)
  })
})
