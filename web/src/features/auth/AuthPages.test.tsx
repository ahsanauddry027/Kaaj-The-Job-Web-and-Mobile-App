import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, expect, it, vi } from 'vitest'
import i18n from '../../i18n'
import { RegisterPage } from './AuthPages'

afterEach(() => {
  vi.unstubAllGlobals()
  document.cookie = 'XSRF-TOKEN=; Max-Age=0; Path=/'
})

it('waits for the emailed code before signing in and preserves a leading zero', async () => {
  await i18n.changeLanguage('en')
  document.cookie = 'XSRF-TOKEN=test; Path=/'
  const registration = { email: 'new@example.test', password: 'Secret@123', role: 'EMPLOYER' }
  const me = { id: 'user-id', email: registration.email, role: 'EMPLOYER', locale: 'en' }
  const fetch = vi.fn().mockResolvedValueOnce(new Response(null, { status: 202 }))
    .mockResolvedValueOnce(Response.json(me))
  vi.stubGlobal('fetch', fetch)
  const client = new QueryClient()
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={['/register']}>
        <Routes>
          <Route path="/register" element={<RegisterPage />} />
          <Route path="/employer" element={<div>Employer dashboard</div>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )

  fireEvent.change(screen.getByLabelText(/email/i), { target: { value: registration.email } })
  fireEvent.change(screen.getByLabelText(/password/i), { target: { value: registration.password } })
  fireEvent.click(screen.getByRole('button', { name: 'Create account' }))
  const code = await screen.findByLabelText(/email code/i)
  expect(client.getQueryData(['me'])).toBeUndefined()
  fireEvent.change(code, { target: { value: '০১২৩৪৫' } })
  fireEvent.click(screen.getByRole('button', { name: 'Verify your email' }))
  await screen.findByText('Employer dashboard')
  expect(fetch.mock.calls.map(([url]) => url)).toEqual(['/api/v1/auth/register', '/api/v1/auth/verify-email'])
  expect(JSON.parse(fetch.mock.calls[1][1].body)).toEqual({ registration, code: '012345' })
  expect(client.getQueryData(['me'])).toEqual(me)
})

it('passes the selected sign-up role to Google before asking for email or password', async () => {
  await i18n.changeLanguage('en')
  render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter><RegisterPage /></MemoryRouter>
    </QueryClientProvider>,
  )
  const google = screen.getByRole('link', { name: 'Continue with Google' })
  expect(google).toHaveAttribute('href', '/api/v1/auth/google?role=EMPLOYER')
  fireEvent.click(screen.getAllByRole('radio').find(input => (input as HTMLInputElement).value === 'SEEKER')!)
  expect(google).toHaveAttribute('href', '/api/v1/auth/google?role=SEEKER')
})
