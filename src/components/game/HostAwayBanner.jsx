// Shown to players while the host's connection is down. The game itself carries on
// (a running question still closes on time); it just cannot move past the next reveal
// until the host is back.
export default function HostAwayBanner({ className = '' }) {
  return (
    <div
      role="status"
      className={`flex items-center gap-3 rounded-xl border border-coral/40 bg-coral/10 px-4 py-3 text-coral ${className}`}
    >
      <svg viewBox="0 0 24 24" className="w-6 h-6 shrink-0" fill="none" stroke="currentColor" strokeWidth="2" aria-hidden="true">
        <path d="M2 8.5a15 15 0 0 1 20 0M5 12a10 10 0 0 1 14 0M8.5 15.5a5 5 0 0 1 7 0" strokeLinecap="round" />
        <path d="M3 3l18 18" strokeLinecap="round" />
      </svg>
      <p className="font-display font-semibold">
        The host lost connection. Waiting for them to come back. The game closes if they don&apos;t return within 10 minutes.
      </p>
    </div>
  );
}