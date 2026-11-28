import { percent } from '../../utils/scoring';

// The reveal for a type-the-answer question: what was accepted, and how many got it.
export default function TypedReveal({ reveal, totalPlayers, typedText = null, size = 'md' }) {
  const { correctAnswers = [], answeredCount = 0, correctCount = 0 } = reveal;
  const total = totalPlayers || answeredCount;
  const big = size === 'lg';
  return (
    <section className="rounded-xl border border-cyan/40 bg-cyan/10 p-5" aria-label="Accepted answers">
      <p className="font-doodle text-lg text-cyan">{correctAnswers.length > 1 ? 'Accepted answers' : 'The answer'}</p>
      <ul className="mt-2 flex flex-wrap gap-2">
        {correctAnswers.map((answer) => (
          <li
            key={answer}
            className={`rounded-lg bg-cyan text-pitch font-display font-bold px-4 py-2 break-words ${
              big ? 'text-2xl sm:text-4xl' : 'text-lg'
            }`}
          >
            {answer}
          </li>
        ))}
      </ul>
      {typedText != null && (
        <p className="mt-3 text-chalk-dim">
          You typed: <span className="font-semibold text-chalk">{typedText}</span>
        </p>
      )}
      <div className="mt-4">
        <p className="font-mono text-sm text-chalk">
          {correctCount} of {total} {total === 1 ? 'player' : 'players'} got it right
        </p>
        <div className="mt-2 h-2 rounded-full bg-turf-light overflow-hidden" aria-hidden="true">
          <div className="h-full bg-cyan" style={{ width: `${percent(correctCount, total)}%` }} />
        </div>
      </div>
    </section>
  );
}