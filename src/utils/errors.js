// Turns whatever a request threw into one sentence a person can act on.
// The backend always sends { message } (see GlobalExceptionHandler), but the
// failures that matter most on free hosting never reach the backend at all:
// timeouts, a sleeping server, a dropped connection.
export function describeError(err, fallback = 'Something went wrong. Please try again.') {
  if (!err) return fallback;

  if (err.code === 'SERVER_UNAVAILABLE') {
    return "The server isn't responding. It may still be waking up, so give it a minute and try again.";
  }
  if (err.code === 'ECONNABORTED' || err.code === 'ETIMEDOUT') {
    return 'The server took too long to answer. Please try again in a moment.';
  }
  if (err.response) {
    if (err.response.status === 429) {
      return err.response.data?.message || 'Too many attempts. Please wait a minute and try again.';
    }
    const message = err.response.data?.message;
    if (message) return message;
    if (err.response.status >= 500) return 'The server hit a problem. Please try again.';
    return fallback;
  }
  // axios gives a request with no response when the network or the server is unreachable.
  if (err.request || err.code === 'ERR_NETWORK') {
    return "Can't reach the server. Check your connection and try again.";
  }
  return fallback;
}