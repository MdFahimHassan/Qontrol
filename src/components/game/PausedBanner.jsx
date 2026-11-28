// Shown to everyone while the host has the clock frozen.
export default function PausedBanner({ children = 'The host paused the game.' }) {
  return (
    <div
      role="status"
      className="flex items-center gap-3 rounded-xl border border-amber/40 bg-amber/10 px-4 py-3 text-amber"
    >
      <svg viewBox="0 0 24 24" className="w-6 h-6 shrink-0" fill="currentColor" aria-hidden="true">
        <rect x="6" y="5" width="4" height="14" rx="1" />
        <rect x="14" y="5" width="4" height="14" rx="1" />
      </svg>
      <p className="font-display font-semibold">{children}</p>
    </div>
  );
}