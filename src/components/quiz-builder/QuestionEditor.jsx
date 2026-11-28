import { useState } from 'react';
import OptionInput from './OptionInput';
import QuizPreview from './QuizPreview';
import Input from '../common/Input';
import {
  MAX_ANSWER_LENGTH,
  MAX_OPTIONS,
  QUESTION_TYPES,
  TRUE_FALSE,
  TYPE_ANSWER,
  convertOptions,
  typeOf,
} from '../../utils/questionTypes';

// Matches the backend rule on CreateQuestionRequest.imageUrl.
export const IMAGE_URL_PATTERN = /^https?:\/\/\S+$/;

// Small thumbnail under the URL field so a host can see the link works before
// saving. It tells them when the link is not a loadable image.
function ImageCheck({ url }) {
  const [failedUrl, setFailedUrl] = useState('');
  if (!url || !IMAGE_URL_PATTERN.test(url)) return null;

  if (failedUrl === url) {
    return (
      <p role="status" className="text-sm text-coral">
        Couldn't load that image. Check the link points straight to an image file.
      </p>
    );
  }
  return (
    <img
      src={url}
      alt="Preview of the question image"
      onError={() => setFailedUrl(url)}
      className="max-h-24 rounded-lg border border-turf-light object-contain"
    />
  );
}

export default function QuestionEditor({ question, qIndex, total = 1, onChange, onRemove }) {
  const [showPreview, setShowPreview] = useState(false);

  const type = typeOf(question);

  const changeType = (e) => {
    const next = e.target.value;
    onChange(qIndex, 'options', convertOptions(question, next));
    onChange(qIndex, 'type', next);
  };

  const setCorrect = (oIndex) =>
    onChange(
      qIndex,
      'options',
      question.options.map((o, i) => ({ ...o, isCorrect: i === oIndex }))
    );

  const setAnswer = (oIndex, text) =>
    onChange(
      qIndex,
      'options',
      question.options.map((o, i) => (i === oIndex ? { ...o, optionText: text } : o))
    );

  const addAnswer = () =>
    onChange(qIndex, 'options', [...question.options, { optionText: '', isCorrect: true }]);

  const removeAnswer = (oIndex) =>
    onChange(
      qIndex,
      'options',
      question.options.filter((_, i) => i !== oIndex)
    );

  const handleOptionChange = (oIndex, field, value) => {
    const updatedOptions = question.options.map((opt, i) => {
      if (i === oIndex) return { ...opt, [field]: value };
      // Selecting a correct answer deselects every other option.
      if (field === 'isCorrect' && value) return { ...opt, isCorrect: false };
      return opt;
    });
    onChange(qIndex, 'options', updatedOptions);
  };

  return (
    <div className="p-6 bg-turf rounded-xl border border-turf-light mb-6 space-y-4 transition-colors hover:border-turf-light/80">
      <div className="flex justify-between items-center">
        <h4 className="font-display font-bold text-lg text-chalk">
          QUESTION {qIndex + 1}
        </h4>
        <div className="flex items-center gap-4">
          <button
            type="button"
            onClick={() => setShowPreview((v) => !v)}
            aria-expanded={showPreview}
            className="text-cyan hover:text-cyan/80 text-sm font-semibold transition-all hover:-translate-y-px"
          >
            {showPreview ? 'Hide preview' : 'Preview'}
          </button>
          <button
            type="button"
            onClick={() => onRemove(qIndex)}
            className="text-coral hover:text-coral/80 text-sm font-semibold transition-all hover:-translate-y-px"
          >
            Remove Question
          </button>
        </div>
      </div>

      <div>
        <label htmlFor={`type-${qIndex}`} className="block font-doodle text-base text-amber/90 mb-1">
          Question type
        </label>
        <select
          id={`type-${qIndex}`}
          value={type}
          onChange={changeType}
          className="w-full sm:w-auto rounded-lg bg-pitch border border-turf-light px-3 py-2 text-chalk focus:outline-none focus:ring-2 focus:ring-cyan"
        >
          {QUESTION_TYPES.map((t) => (
            <option key={t.value} value={t.value}>
              {t.label}
            </option>
          ))}
        </select>
      </div>

      <Input
        label="Question Text"
        required
        value={question.questionText}
        onChange={(e) => onChange(qIndex, 'questionText', e.target.value)}
        placeholder="What is the capital of France?"
      />

      <div className="space-y-2">
        <Input
          label="Image URL (optional)"
          type="url"
          maxLength={255}
          value={question.imageUrl ?? ''}
          onChange={(e) => onChange(qIndex, 'imageUrl', e.target.value)}
          placeholder="https://example.com/photo.jpg"
          error={
            question.imageUrl?.trim() && !IMAGE_URL_PATTERN.test(question.imageUrl.trim())
              ? 'Image links must start with http:// or https://'
              : undefined
          }
        />
        <ImageCheck url={question.imageUrl?.trim()} />
      </div>

      <div className="grid grid-cols-2 gap-4">
        <Input
          label="Time Limit (s)"
          type="number"
          min="5"
          max="120"
          value={question.timeLimitSeconds}
          onChange={(e) => onChange(qIndex, 'timeLimitSeconds', parseInt(e.target.value) || 20)}
          fieldClassName="font-mono"
        />
        <Input
          label="Points"
          type="number"
          value={question.points}
          onChange={(e) => onChange(qIndex, 'points', parseInt(e.target.value) || 1000)}
          fieldClassName="font-mono"
        />
      </div>

      {type === TRUE_FALSE && (
        <fieldset className="pt-2">
          <legend className="block font-doodle text-base text-amber/90 mb-2">
            Which one is correct?
          </legend>
          <div className="grid grid-cols-2 gap-3">
            {question.options.map((o, i) => (
              <button
                key={i}
                type="button"
                aria-pressed={o.isCorrect}
                onClick={() => setCorrect(i)}
                className={`rounded-lg border-2 px-4 py-3 font-display font-bold transition-colors ${
                  o.isCorrect
                    ? 'border-cyan bg-cyan/10 text-cyan'
                    : 'border-turf-light text-chalk-dim hover:border-chalk-dim'
                }`}
              >
                {o.optionText}
              </button>
            ))}
          </div>
        </fieldset>
      )}

      {type === TYPE_ANSWER && (
        <div className="space-y-3 pt-2">
          <p className="block font-doodle text-base text-amber/90">Accepted answers</p>
          <p className="text-sm text-chalk-dim">
            Players type their answer. Capital letters, accents and extra spaces are ignored, so
            "Café" matches "cafe". Add other spellings you want to accept.
          </p>
          {question.options.map((o, i) => (
            <div key={i} className="flex items-end gap-2">
              <Input
                label={`Accepted answer ${i + 1}`}
                required
                maxLength={MAX_ANSWER_LENGTH}
                value={o.optionText}
                onChange={(e) => setAnswer(i, e.target.value)}
                className="flex-1"
              />
              {question.options.length > 1 && (
                <button
                  type="button"
                  onClick={() => removeAnswer(i)}
                  aria-label={`Remove accepted answer ${i + 1}`}
                  className="mb-1 px-3 py-2 text-coral hover:text-coral/80 text-sm font-semibold"
                >
                  Remove
                </button>
              )}
            </div>
          ))}
          {question.options.length < MAX_OPTIONS && (
            <button
              type="button"
              onClick={addAnswer}
              className="text-cyan hover:text-cyan/80 text-sm font-semibold"
            >
              + Add another accepted answer
            </button>
          )}
        </div>
      )}

      {type !== TRUE_FALSE && type !== TYPE_ANSWER && (
        <div className="space-y-3 pt-2">
          <label className="block font-doodle text-base text-amber/90">
            Options — select the correct answer
          </label>
          {question.options.map((option, oIndex) => (
            <OptionInput
              key={oIndex}
              index={oIndex}
              option={option}
              groupName={`correct-${qIndex}`}
              onChange={handleOptionChange}
            />
          ))}
        </div>
      )}

      {showPreview && <QuizPreview question={question} index={qIndex} total={total} />}
    </div>
  );
}