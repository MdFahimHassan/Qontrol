import api from './api';
import { ensureAwake } from './serverStatus';

// Login and register are the first things a host does, often right after the
// free server went to sleep. Wait for it to wake (shared with the page-load
// warm-up ping) so these calls don't run into the 30s request timeout.
export const authService = {
  login: async (credentials) => {
    // credentials: { email, password }
    await ensureAwake();
    const response = await api.post('/api/auth/login', credentials);
    return response.data; // { token, id, username, email }
  },

  register: async (userData) => {
    // userData: { username, email, password }
    await ensureAwake();
    const response = await api.post('/api/auth/register', userData);
    return response.data; // { token, id, username, email }: same shape as login
  },
};