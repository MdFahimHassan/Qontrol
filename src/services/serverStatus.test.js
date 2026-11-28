import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';

vi.mock('./api', () => ({ default: { get: vi.fn() } }));

import api from './api';
import {
  ensureAwake,
  getServerStatus,
  __resetServerStatusForTests,
  SLOW_AFTER_MS,
  RETRY_DELAY_MS,
  WAKE_DEADLINE_MS,
  FRESH_FOR_MS,
} from './serverStatus';

describe('serverStatus', () => {
  beforeEach(() => {
    vi.useFakeTimers();
    api.get.mockReset();
    __resetServerStatusForTests();
  });
  afterEach(() => {
    vi.useRealTimers();
  });

  it('becomes ready when the health check answers', async () => {
    api.get.mockResolvedValue({ data: { status: 'ok' } });
    await ensureAwake();
    expect(getServerStatus()).toBe('ready');
    expect(api.get).toHaveBeenCalledWith('/api/health', expect.objectContaining({ timeout: expect.any(Number) }));
  });

  it('shares one ping between callers and skips it while the answer is fresh', async () => {
    api.get.mockResolvedValue({});
    await Promise.all([ensureAwake(), ensureAwake()]);
    expect(api.get).toHaveBeenCalledTimes(1);

    await ensureAwake();
    expect(api.get).toHaveBeenCalledTimes(1);

    vi.setSystemTime(Date.now() + FRESH_FOR_MS + 1);
    await ensureAwake();
    expect(api.get).toHaveBeenCalledTimes(2);
  });

  it('reports "waking" while the server is slow, then "ready" once it answers', async () => {
    let answer;
    api.get.mockImplementation(() => new Promise((resolve) => (answer = resolve)));
    const done = ensureAwake();
    expect(getServerStatus()).toBe('checking');

    await vi.advanceTimersByTimeAsync(SLOW_AFTER_MS + 10);
    expect(getServerStatus()).toBe('waking');

    answer({});
    await done;
    expect(getServerStatus()).toBe('ready');
  });

  it('retries failed attempts (e.g. 503 while the host boots)', async () => {
    api.get.mockRejectedValueOnce(new Error('503')).mockRejectedValueOnce(new Error('503')).mockResolvedValue({});
    const done = ensureAwake();
    await vi.advanceTimersByTimeAsync(RETRY_DELAY_MS * 2 + 10);
    await done;
    expect(api.get).toHaveBeenCalledTimes(3);
    expect(getServerStatus()).toBe('ready');
  });

  it('gives up with SERVER_UNAVAILABLE after the deadline', async () => {
    api.get.mockRejectedValue(new Error('down'));
    const done = ensureAwake();
    const outcome = expect(done).rejects.toMatchObject({ code: 'SERVER_UNAVAILABLE' });
    await vi.advanceTimersByTimeAsync(WAKE_DEADLINE_MS + RETRY_DELAY_MS);
    await outcome;
    expect(getServerStatus()).toBe('down');
  });
});