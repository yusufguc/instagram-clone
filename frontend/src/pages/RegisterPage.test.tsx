import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { AuthProvider } from '../auth/AuthProvider'
import { setAccessToken } from '../auth/session'
import { json, mockApi } from '../test/mockApi'
import RegisterPage from './RegisterPage'

afterEach(() => {
  setAccessToken(null)
  vi.unstubAllGlobals()
  document.title = ''
})

async function submitWith(registerAnswer: () => Response) {
  const api = mockApi({
    'POST /api/auth/refresh': () => json(401),
    'POST /api/auth/register': registerAnswer,
  })
  render(
    <MemoryRouter initialEntries={['/kayit']}>
      <AuthProvider>
        <RegisterPage />
      </AuthProvider>
    </MemoryRouter>,
  )
  await userEvent.type(await screen.findByLabelText(/Kullanıcı adı/), 'alice')
  await userEvent.type(screen.getByLabelText(/E-posta/), 'alice@example.com')
  await userEvent.type(screen.getByLabelText('Şifre'), 'password123')
  await userEvent.click(screen.getByRole('button', { name: 'Kayıt ol' }))
  return api
}

describe('RegisterPage, the username rule', () => {
  it('asks for the same characters and length the server accepts', async () => {
    await submitWith(() => json(409, { error: 'username already taken: alice' }))

    const field = screen.getByLabelText(/Kullanıcı adı/)
    expect(field).toHaveAttribute('pattern', '[A-Za-z0-9._]{3,30}')
    expect(field).toHaveAttribute('maxlength', '30')
    expect(screen.getByText('3–30 karakter: harf, rakam, . ve _')).toBeInTheDocument()
  })
})

describe('RegisterPage, a refused registration', () => {
  it('says the e-mail is taken when the API says the e-mail is registered', async () => {
    await submitWith(() => json(409, { error: 'email already registered: alice@example.com' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('Bu e-posta zaten kayıtlı.')
  })

  it('says the username is taken when the API says the username is taken', async () => {
    await submitWith(() => json(409, { error: 'username already taken: alice' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('Bu kullanıcı adı alınmış.')
    expect(screen.queryByText('Bu e-posta zaten kayıtlı.')).not.toBeInTheDocument()
  })

  it('falls back to the e-mail message for a 409 without a recognisable text', async () => {
    await submitWith(() => json(409))

    expect(await screen.findByRole('alert')).toHaveTextContent('Bu e-posta zaten kayıtlı.')
  })
})
