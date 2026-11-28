import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Routes, Route } from 'react-router-dom';

vi.mock('../services/authService', () => ({
  authService: { register: vi.fn(), login: vi.fn() },
}));
vi.mock('../services/serverStatus', () => ({
  useServerStatus: vi.fn(() => 'ready'),
  ensureAwake: vi.fn(() => Promise.resolve()),
}));

import { authService } from '../services/authService';
import { useServerStatus } from '../services/serverStatus';
import { AuthProvider } from '../context/AuthContext';
import RegisterPage from './RegisterPage';

function renderPage() {
  return render(
    <MemoryRouter initialEntries={['/register']}>
      <AuthProvider>
        <Routes>
          <Route path="/register" element={<RegisterPage />} />
          <Route path="/dashboard" element={<p>Dashboard page</p>} />
          <Route path="/login" element={<p>Login page</p>} />
        </Routes>
      </AuthProvider>
    </MemoryRouter>
  );
}

async function fillAndSubmit(user) {
  await user.type(screen.getByLabelText('Username'), 'FahimDev');
  await user.type(screen.getByLabelText('Email'), 'fahim@example.com');
  await user.type(screen.getByLabelText('Password'), 'secret123');
  await user.click(screen.getByRole('button', { name: /register/i }));
}

describe('RegisterPage', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    useServerStatus.mockReturnValue('ready');
  });

  it('logs the new host in and opens the dashboard', async () => {
    authService.register.mockResolvedValue({ token: 'jwt-1', id: 7, username: 'FahimDev', email: 'fahim@example.com' });
    const user = userEvent.setup();
    renderPage();
    await fillAndSubmit(user);

    expect(await screen.findByText('Dashboard page')).toBeInTheDocument();
    expect(authService.register).toHaveBeenCalledWith({
      username: 'FahimDev',
      email: 'fahim@example.com',
      password: 'secret123',
    });
    expect(localStorage.getItem('token')).toBe('jwt-1');
    expect(JSON.parse(localStorage.getItem('user'))).toEqual({ id: 7, username: 'FahimDev', email: 'fahim@example.com' });
  });

  it('falls back to the login page if the response has no token', async () => {
    authService.register.mockResolvedValue({ id: 7 });
    const user = userEvent.setup();
    renderPage();
    await fillAndSubmit(user);
    expect(await screen.findByText('Login page')).toBeInTheDocument();
    expect(localStorage.getItem('token')).toBeNull();
  });

  it('shows the backend message and stops the spinner on failure', async () => {
    authService.register.mockRejectedValue({ response: { status: 409, data: { message: 'Username is already taken' } } });
    const user = userEvent.setup();
    renderPage();
    await fillAndSubmit(user);

    expect(await screen.findByRole('alert')).toHaveTextContent('Username is already taken');
    expect(screen.getByRole('button', { name: /register/i })).toBeEnabled();
  });

  it('shows a helpful message when the server never answers', async () => {
    authService.register.mockRejectedValue(Object.assign(new Error('x'), { code: 'SERVER_UNAVAILABLE' }));
    const user = userEvent.setup();
    renderPage();
    await fillAndSubmit(user);
    expect(await screen.findByRole('alert')).toHaveTextContent(/waking up/i);
  });

  it('explains the wait while the server is waking', async () => {
    useServerStatus.mockReturnValue('waking');
    renderPage();
    expect(screen.getByRole('status')).toHaveTextContent(/waking up the server/i);
  });

  it('shows no notice when the server is awake', () => {
    renderPage();
    expect(screen.queryByText(/waking up the server/i)).not.toBeInTheDocument();
  });

  it('keeps the form constraints in sync with the backend rules', () => {
    renderPage();
    expect(screen.getByLabelText('Username')).toHaveAttribute('minlength', '3');
    expect(screen.getByLabelText('Password')).toHaveAttribute('minlength', '6');
    expect(screen.getByLabelText('Password')).toHaveAttribute('autocomplete', 'new-password');
  });

  it('waits for the server before submitting (button label while waking)', async () => {
    useServerStatus.mockReturnValue('waking');
    let release;
    authService.register.mockImplementation(() => new Promise((r) => (release = r)));
    const user = userEvent.setup();
    renderPage();
    await fillAndSubmit(user);
    await waitFor(() => expect(screen.getByRole('button', { name: /waking server/i })).toBeDisabled());
    release({ token: 't', id: 1, username: 'a', email: 'b' });
  });
});