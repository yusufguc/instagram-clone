import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'
import { FormField } from './FormField'

describe('FormField', () => {
  it('renders the hint and links it with aria-describedby', () => {
    render(<FormField label="Kullanıcı adı" name="username" hint="3–30 karakter: harf, rakam, . ve _" />)
    const input = screen.getByLabelText('Kullanıcı adı')
    expect(screen.getByText('3–30 karakter: harf, rakam, . ve _')).toHaveAttribute('id', 'username-hint')
    expect(input).toHaveAttribute('aria-describedby', 'username-hint')
  })

  it('lists the error first and the hint second, and keeps the hint visible', () => {
    render(<FormField label="Kullanıcı adı" name="username" hint="3–30 karakter: harf, rakam, . ve _" error="Çok kısa" />)
    expect(screen.getByLabelText('Kullanıcı adı')).toHaveAttribute('aria-describedby', 'username-error username-hint')
    expect(screen.getByText('3–30 karakter: harf, rakam, . ve _')).toBeInTheDocument()
    expect(screen.getByText('Çok kısa')).toBeInTheDocument()
  })

  it('has no aria-describedby without hint or error', () => {
    render(<FormField label="E-posta" name="email" />)
    expect(screen.getByLabelText('E-posta')).not.toHaveAttribute('aria-describedby')
  })

  it('toggles password visibility with a stable accessible name', async () => {
    const user = userEvent.setup()
    render(<FormField label="Şifre" name="password" type="password" />)
    const input = screen.getByLabelText('Şifre')
    const toggle = screen.getByRole('button', { name: 'Şifreyi göster' })
    expect(input).toHaveAttribute('type', 'password')
    expect(toggle).toHaveAttribute('aria-pressed', 'false')

    await user.click(toggle)
    expect(input).toHaveAttribute('type', 'text')
    expect(toggle).toHaveAttribute('aria-pressed', 'true')

    await user.click(toggle)
    expect(input).toHaveAttribute('type', 'password')
    expect(toggle).toHaveAttribute('aria-pressed', 'false')
  })

  it('resolves the label to the input only, not the toggle', () => {
    render(<FormField label="Şifre" name="password" type="password" />)
    expect(screen.getByLabelText('Şifre').tagName).toBe('INPUT')
  })

  it('renders no toggle for non-password fields', () => {
    render(<FormField label="E-posta" name="email" type="email" />)
    expect(screen.queryByRole('button')).toBeNull()
  })
})
