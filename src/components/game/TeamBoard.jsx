import { formatScore } from '../../utils/scoring';
import { teamOf } from '../../utils/questionTypes';

/**
 * Teams ranked by the average score of their players. `meTeam` highlights the
 * viewer's own team. Rows come from the server already ranked.
 */
export default function TeamBoard({ teams, meTeam = null, className = '' }) {
  if (!teams?.length) return null;
  return (
    <ol className={`space-y-2 ${className}`} aria-label="Team standings">
      {teams.map((entry) => {
        const team = teamOf(entry.teamIndex);
        const mine = entry.teamIndex === meTeam;
        return (
          <li
            key={entry.teamIndex}
            className={`flex items-center gap-3 rounded-xl border px-4 py-3 ${
              mine ? `${team.border} ${team.soft}` : 'border-turf-light bg-turf'
            }`}
          >
            <span className="w-8 text-center font-mono font-bold text-xl text-chalk-dim">{entry.rank}</span>
            <span className={`inline-block w-3 h-3 rounded-full shrink-0 ${team.dot}`} aria-hidden="true" />
            <span className="flex-1 min-w-0">
              <span className={`block truncate font-display font-semibold ${team.text}`}>
                Team {team.name}
                {mine && <span className="font-doodle text-chalk-dim"> (your team)</span>}
              </span>
              <span className="block text-xs text-chalk-dim">
                {entry.memberCount} {entry.memberCount === 1 ? 'player' : 'players'}, average score
              </span>
            </span>
            {entry.gained > 0 && (
              <span className="font-mono text-sm text-cyan">+{formatScore(entry.gained)}</span>
            )}
            <span className="font-mono font-bold tabular-nums text-chalk">{formatScore(entry.score)}</span>
          </li>
        );
      })}
    </ol>
  );
}