import { useEffect, useState } from 'react';
import Button from '../common/Button';
import { TEAMS } from '../../utils/questionTypes';

const CHOICES = [
  { teams: 0, label: 'Everyone for themselves', hint: 'Each player scores on their own' },
  { teams: 2, label: '2 teams' },
  { teams: 3, label: '3 teams' },
  { teams: 4, label: '4 teams' },
];

// Asked before a lobby opens: play solo, or split players into 2-4 teams.
export default function HostOptionsModal({ open, quizTitle, busy = false, onStart, onCancel }) {
  const [teams, setTeams] = useState(0);

  useEffect(() => {
    if (!open) return undefined;
    setTeams(0);
    const onKey = (e) => e.key === 'Escape' && !busy && onCancel?.();
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [open, busy, onCancel]);

  if (!open) return null;

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center px-4 bg-pitch/70 backdrop-blur-sm"
      role="dialog"
      aria-modal="true"
      aria-labelledby="host-options-title"
      onClick={() => !busy && onCancel?.()}
    >
      <div
        className="w-full max-w-md p-6 bg-turf border border-turf-light rounded-xl shadow-2xl animate-rise-in"
        onClick={(e) => e.stopPropagation()}
      >
        <h3 id="host-options-title" className="font-display font-bold text-xl text-chalk">
          Host live
        </h3>
        {quizTitle && <p className="font-doodle text-lg text-chalk-dim mt-1 truncate">{quizTitle}</p>}

        <fieldset className="mt-5">
          <legend className="text-sm font-medium text-chalk-dim mb-2">How should players compete?</legend>
          <div className="space-y-2">
            {CHOICES.map((choice) => (
              <label
                key={choice.teams}
                className={`flex items-center gap-3 rounded-lg border px-4 py-3 cursor-pointer transition-colors ${
                  teams === choice.teams ? 'border-amber bg-amber/10' : 'border-turf-light bg-pitch hover:border-turf-light/70'
                }`}
              >
                <input
                  type="radio"
                  name="team-mode"
                  value={choice.teams}
                  checked={teams === choice.teams}
                  onChange={() => setTeams(choice.teams)}
                  className="w-4 h-4 accent-amber"
                />
                <span className="flex-1">
                  <span className="block font-display font-semibold text-chalk">{choice.label}</span>
                  {choice.hint && <span className="block text-xs text-chalk-dim">{choice.hint}</span>}
                </span>
                {choice.teams > 0 && (
                  <span className="flex gap-1" aria-hidden="true">
                    {TEAMS.slice(0, choice.teams).map((t) => (
                      <span key={t.name} className={`w-3 h-3 rounded-full ${t.dot}`} />
                    ))}
                  </span>
                )}
              </label>
            ))}
          </div>
          {teams > 0 && (
            <p className="mt-2 text-xs text-chalk-dim">
              Players are placed on the smallest team as they join. A team's score is the average of its players.
            </p>
          )}
        </fieldset>

        <div className="mt-6 flex gap-3">
          <Button variant="ghost" size="sm" className="flex-1" onClick={onCancel} disabled={busy}>
            Cancel
          </Button>
          <Button size="sm" className="flex-1" loading={busy} onClick={() => onStart(teams)}>
            Open lobby
          </Button>
        </div>
      </div>
    </div>
  );
}