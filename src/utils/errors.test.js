import { describe, it, expect } from 'vitest';
import { describeError } from './errors';

describe('describeError', () => {
  it('uses the backend message when there is one', () => {
    const err = { response: { status: 409, data: { message: 'Username is already taken' } } };
    expect(describeError(err)).toBe('Username is already taken');
  });

  it('explains a sleeping server', () => {
    expect(describeError({ code: 'SERVER_UNAVAILABLE' })).toMatch(/waking up/i);
  });

  it('explains a timeout', () => {
    expect(describeError({ code: 'ECONNABORTED' })).toMatch(/too long/i);
  });

  it('explains an unreachable server (request sent, no response)', () => {
    expect(describeError({ request: {}, code: 'ERR_NETWORK' })).toMatch(/can't reach/i);
  });

  it('keeps the rate-limit message', () => {
    const err = { response: { status: 429, data: {} } };
    expect(describeError(err)).toMatch(/too many attempts/i);
  });

  it('gives a generic 5xx message when the body has none', () => {
    expect(describeError({ response: { status: 502, data: '' } })).toMatch(/server hit a problem/i);
  });

  it('falls back to the caller-supplied text', () => {
    expect(describeError(new Error('boom'), 'Registration failed.')).toBe('Registration failed.');
  });
});