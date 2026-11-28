import { teamOf } from '../../utils/questionTypes';

// A small coloured dot for a player's team. The team name is always available
// as text (visible with `showName`, otherwise to screen readers) so colour is
// never the only signal.
export default function TeamBadge({ teamIndex, showName = false, className = '' }) {
  const team = teamOf(teamIndex);
  if (!team) return null;
  return (
    <span className={`inline-flex items-center gap-1.5 ${className}`} title={`Team ${team.name}`}>
      <span className={`inline-block w-2.5 h-2.5 rounded-full shrink-0 ${team.dot}`} aria-hidden="true" />
      <span className={showName ? `font-display font-semibold ${team.text}` : 'sr-only'}>Team {team.name}</span>
    </span>
  );
}