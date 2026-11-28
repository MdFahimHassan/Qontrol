import { ensureAwake, useServerStatus } from '../../services/serverStatus';
import LoadingSpinner from './LoadingSpinner';

// Shown on screens that need the backend right away (login, register). Says
// why things are slow instead of leaving a bare spinner, and disappears once
// the server answers. Renders nothing while the server is awake.
export default function ServerWakeNotice({ className = '' }) {
  const status = useServerStatus();

  if (status === 'waking') {
    return (
      <div
        role="status"
        className={`flex items-start gap-3 p-3 text-sm text-amber bg-amber/10 border border-amber/30 rounded-lg ${className}`}
      >
        {/* The notice itself is the live region; hide the spinner's own status role. */}
        <span aria-hidden="true" className="mt-0.5 shrink-0">
          <LoadingSpinner size={16} />
        </span>
        <p>
          Waking up the server. It sleeps when idle, so this can take up to a minute. You can
          fill in the form meanwhile.
        </p>
      </div>
    );
  }

  if (status === 'down') {
    return (
      <div
        role="alert"
        className={`flex items-start justify-between gap-3 p-3 text-sm text-coral bg-coral/10 border border-coral/30 rounded-lg ${className}`}
      >
        <p>The server isn't responding right now.</p>
        <button
          type="button"
          onClick={() => ensureAwake().catch(() => {})}
          className="shrink-0 font-semibold underline underline-offset-2 hover:text-coral/80"
        >
          Try again
        </button>
      </div>
    );
  }

  return null;
}