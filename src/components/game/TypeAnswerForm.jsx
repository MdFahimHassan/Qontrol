import { useState } from 'react';
import Button from '../common/Button';
import { MAX_ANSWER_LENGTH } from '../../utils/questionTypes';

// The player's answer box for type-the-answer questions. Once an answer is
// locked in, it shows what they sent instead of the empty field.
export default function TypeAnswerForm({ onSubmit, disabled = false, submittedText = null }) {
  const [text, setText] = useState('');

  if (submittedText != null) {
    return (
      <div className="rounded-xl border border-cyan/40 bg-cyan/10 p-4" role="status">
        <p className="font-doodle text-lg text-cyan">Answer locked in</p>
        <p className="mt-1 font-display font-bold text-2xl text-chalk break-words">{submittedText}</p>
      </div>
    );
  }

  const trimmed = text.trim();
  const submit = (e) => {
    e.preventDefault();
    if (!trimmed || disabled) return;
    onSubmit(trimmed);
  };

  return (
    <form onSubmit={submit} className="space-y-3">
      <label htmlFor="typed-answer" className="block font-doodle text-lg text-amber/90">
        Type your answer
      </label>
      <input
        id="typed-answer"
        type="text"
        value={text}
        onChange={(e) => setText(e.target.value)}
        maxLength={MAX_ANSWER_LENGTH}
        disabled={disabled}
        autoComplete="off"
        autoCorrect="off"
        autoCapitalize="off"
        spellCheck={false}
        enterKeyHint="send"
        placeholder="Your answer"
        className="w-full px-4 py-4 bg-pitch border-2 border-turf-light rounded-xl text-chalk text-xl font-display font-semibold outline-none transition-colors focus:border-amber disabled:opacity-50"
      />
      <Button type="submit" size="lg" className="w-full" disabled={disabled || !trimmed}>
        Lock in answer
      </Button>
    </form>
  );
}