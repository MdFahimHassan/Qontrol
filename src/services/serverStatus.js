import { useSyncExternalStore } from 'react';
import api from './api';

// Free hosting (Render) puts the backend to sleep after ~15 idle minutes and
// the first request afterwards can take a minute or more. Instead of leaving
// people on a spinner, we poke /api/health as soon as the app opens, keep
// retrying until it answers, and let the UI say what is going on.
//
//   checking → asked, no answer yet (short: normal when the server is awake)
//   waking   → still no answer after SLOW_AFTER_MS: the server is probably asleep
//   ready    → /api/health answered
//   down     → gave up after WAKE_DEADLINE_MS

export const WAKE_DEADLINE_MS = 90_000; // how long we keep trying in total
export const SLOW_AFTER_MS = 3_000; // when "checking" becomes "waking"
export const RETRY_DELAY_MS = 3_000; // pause between failed attempts
export const FRESH_FOR_MS = 10 * 60_000; // Render sleeps after ~15 min; re-check before that

let status = 'checking';
let lastOkAt = 0;
let inflight = null;
const listeners = new Set();

function setStatus(next) {
  if (status === next) return;
  status = next;
  listeners.forEach((fn) => fn());
}

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function pingUntilReady() {
  const startedAt = Date.now();
  const slowTimer = setTimeout(() => {
    if (status === 'checking') setStatus('waking');
  }, SLOW_AFTER_MS);

  try {
    while (Date.now() - startedAt < WAKE_DEADLINE_MS) {
      try {
        const remaining = WAKE_DEADLINE_MS - (Date.now() - startedAt);
        // Requests held open by a waking server are fine; cap each attempt at the time we have left.
        await api.get('/api/health', { timeout: Math.max(remaining, 1_000) });
        lastOkAt = Date.now();
        setStatus('ready');
        return;
      } catch {
        // 502/503 from the host's proxy or a dropped connection while it boots: try again shortly.
        if (Date.now() - startedAt + RETRY_DELAY_MS >= WAKE_DEADLINE_MS) break;
        await sleep(RETRY_DELAY_MS);
      }
    }
    setStatus('down');
    const error = new Error('The server did not respond in time.');
    error.code = 'SERVER_UNAVAILABLE';
    throw error;
  } finally {
    clearTimeout(slowTimer);
  }
}

/**
 * Resolves once the backend answers. Returns immediately if it answered recently.
 * Rejects with `code: 'SERVER_UNAVAILABLE'` if it never does. Safe to call from
 * several places at once: they all share one ping.
 */
export function ensureAwake() {
  if (status === 'ready' && Date.now() - lastOkAt < FRESH_FOR_MS) return Promise.resolve();
  if (!inflight) {
    setStatus('checking');
    inflight = pingUntilReady().finally(() => {
      inflight = null;
    });
  }
  return inflight;
}

/** Fire-and-forget warm-up for app start. Failures are surfaced through the status, not thrown. */
export function warmUp() {
  ensureAwake().catch(() => {});
}

export function getServerStatus() {
  return status;
}

function subscribe(fn) {
  listeners.add(fn);
  return () => listeners.delete(fn);
}

/** React hook: 'checking' | 'waking' | 'ready' | 'down' */
export function useServerStatus() {
  return useSyncExternalStore(subscribe, getServerStatus, getServerStatus);
}

// Test helper: put the module back in its initial state.
export function __resetServerStatusForTests() {
  status = 'checking';
  lastOkAt = 0;
  inflight = null;
  listeners.clear();
}