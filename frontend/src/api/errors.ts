export class ApiError extends Error {
  readonly status: number
  readonly fieldErrors: Record<string, string>

  constructor(status: number, message: string, fieldErrors: Record<string, string> = {}) {
    super(message)
    this.status = status
    this.fieldErrors = fieldErrors
  }
}

const MESSAGES: Record<number, string> = {
  401: 'Oturum geçersiz. Lütfen tekrar giriş yap.',
  403: 'Bu işlem için yetkin yok.',
  404: 'Aradığın şey bulunamadı.',
  409: 'Bu işlem şu an yapılamıyor.',
  413: 'Dosya çok büyük. En fazla 10 MB yükleyebilirsin.',
  429: 'Çok fazla deneme yaptın. Biraz bekleyip tekrar dene.',
}
const FIELD_ERRORS_MESSAGE = 'İşaretli alanları düzeltip tekrar dene.'
const DEFAULT_MESSAGE = 'Bir şeyler ters gitti. Lütfen tekrar dene.'

// The API answers validation failures (400) with { field: message } and other
// failures with { error: message }; neither shape is declared in the OpenAPI
// document, so the body arrives untyped. The "error" text is English and meant
// for developers, so the UI uses its own Turkish message per status instead.
export function toApiError(status: number, body: unknown): ApiError {
  const fieldErrors = status === 400 ? extractFieldErrors(body) : {}
  if (Object.keys(fieldErrors).length > 0) {
    return new ApiError(status, FIELD_ERRORS_MESSAGE, fieldErrors)
  }
  return new ApiError(status, MESSAGES[status] ?? DEFAULT_MESSAGE)
}

function extractFieldErrors(body: unknown): Record<string, string> {
  if (typeof body !== 'object' || body === null || Array.isArray(body) || 'error' in body) return {}
  const entries = Object.entries(body)
  return entries.every(([, value]) => typeof value === 'string') ? Object.fromEntries(entries as [string, string][]) : {}
}
