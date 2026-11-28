import { formatScore, percent } from '../../utils/scoring';
import { MULTIPLE_CHOICE, QUESTION_TYPES } from '../../utils/questionTypes';

const TYPE_LABEL = Object.fromEntries(QUESTION_TYPES.map((t) => [t.value, t.label]));

function seconds(ms) {
  return `${(ms / 1000).toFixed(1)}s`;
}

/**
 * Post-game analytics for the host: how each question went, and which one was
 * hardest. Counts only: no player is named here.
 */
export default function QuestionBreakdown({ stats }) {
  if (!stats?.length) return null;

  const played = stats.filter((s) => !s.skipped && s.totalPlayers > 0);
  const rate = (s) => percent(s.correct, s.totalPlayers);
  let hardest = null;
  let easiest = null;
  for (const s of played) {
    if (!hardest || rate(s) < rate(hardest)) hardest = s;
    if (!easiest || rate(s) > rate(easiest)) easiest = s;
  }
  const showSummary = played.length > 1 && hardest && easiest && hardest !== easiest;

  return (
    <section aria-labelledby="breakdown-title" className="max-w-3xl mx-auto">
      <h2 id="breakdown-title" className="font-display font-bold text-xl mb-1">
        How each question went
      </h2>
      {showSummary && (
        <p className="font-doodle text-lg text-chalk-dim mb-4">
          Hardest: question {hardest.questionIndex + 1} ({rate(hardest)}% right). Easiest: question{' '}
          {easiest.questionIndex + 1} ({rate(easiest)}% right).
        </p>
      )}
      <ol className="space-y-3 mt-4">
        {stats.map((s) => {
          const pct = rate(s);
          const isHardest = showSummary && s === hardest;
          return (
            <li
              key={s.questionIndex}
              className={`rounded-xl border p-4 ${isHardest ? 'border-coral/50 bg-coral/5' : 'border-turf-light bg-turf'}`}
            >
              <div className="flex items-start gap-3">
                <span className="font-mono font-bold text-chalk-dim w-6 shrink-0">{s.questionIndex + 1}</span>
                <div className="flex-1 min-w-0">
                  <p className="font-display font-semibold text-chalk break-words">{s.text}</p>
                  <p className="mt-0.5 text-xs text-chalk-dim">
                    {TYPE_LABEL[s.type || MULTIPLE_CHOICE]}
                    {s.correctAnswer ? ` · answer: ${s.correctAnswer}` : ''}
                  </p>
                </div>
                {isHardest && (
                  <span className="shrink-0 rounded-full border border-coral/40 px-2 py-0.5 text-xs font-semibold text-coral">
                    Hardest
                  </span>
                )}
              </div>

              {s.skipped ? (
                <p className="mt-3 text-sm text-chalk-dim">Skipped: nobody scored on this one.</p>
              ) : (
                <div className="mt-3">
                  <div className="h-2 rounded-full bg-turf-light overflow-hidden" aria-hidden="true">
                    <div className="h-full bg-cyan" style={{ width: `${pct}%` }} />
                  </div>
                  <p className="mt-1.5 font-mono text-xs text-chalk-dim">
                    {s.correct} of {formatScore(s.totalPlayers)} right ({pct}%)
                    {s.answered > 0 ? ` · average answer time ${seconds(s.avgResponseMs)}` : ' · nobody answered'}
                  </p>
                </div>
              )}
            </li>
          );
        })}
      </ol>
    </section>
  );
}