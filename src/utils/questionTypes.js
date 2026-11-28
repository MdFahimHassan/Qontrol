// The three ways a question can be answered, and the option shapes each one needs.
// Keep in step with QuestionType.java and the validation in QuizService.java.

export const MULTIPLE_CHOICE = 'MULTIPLE_CHOICE';
export const TRUE_FALSE = 'TRUE_FALSE';
export const TYPE_ANSWER = 'TYPE_ANSWER';

export const MAX_OPTIONS = 6;
export const MAX_ANSWER_LENGTH = 100; // what a player may type

export const QUESTION_TYPES = [
  { value: MULTIPLE_CHOICE, label: 'Multiple choice' },
  { value: TRUE_FALSE, label: 'True / False' },
  { value: TYPE_ANSWER, label: 'Type the answer' },
];

/** Quizzes saved before question types existed have no `type`. */
export function typeOf(question) {
  return question?.type || MULTIPLE_CHOICE;
}

const blank = () => ({ optionText: '', isCorrect: false });

export function newQuestion(type = MULTIPLE_CHOICE) {
  return {
    type,
    questionText: '',
    imageUrl: '',
    timeLimitSeconds: 20,
    points: 1000,
    options: convertOptions({ type: MULTIPLE_CHOICE, options: [blank(), blank(), blank(), blank()] }, type),
  };
}

/**
 * The options a question should have after its type changes. Keeps whatever the
 * host already typed where that makes sense (e.g. the correct answer becomes the
 * first accepted answer) so switching type never throws their work away.
 */
export function convertOptions(question, nextType) {
  const prevType = typeOf(question);
  const prev = question.options || [];
  if (nextType === prevType) return prev;

  const correct = prev.find((o) => o.isCorrect);
  const correctText = (correct?.optionText || '').trim();

  if (nextType === TRUE_FALSE) {
    const lower = correctText.toLowerCase();
    return [
      { optionText: 'True', isCorrect: lower === 'true' },
      { optionText: 'False', isCorrect: lower === 'false' },
    ];
  }
  if (nextType === TYPE_ANSWER) {
    return [{ optionText: prevType === TRUE_FALSE ? '' : correctText, isCorrect: true }];
  }
  // back to multiple choice
  if (prevType === TRUE_FALSE) return [...prev.map((o) => ({ ...o })), blank(), blank()];
  return [{ optionText: prev[0]?.optionText || '', isCorrect: true }, blank(), blank(), blank()];
}

/** First problem with a question, as a sentence for the host, or '' if it is fine. */
export function questionProblem(q, number, imageUrlPattern) {
  if (!q.questionText.trim()) return `Question ${number} needs some text.`;
  const imageUrl = (q.imageUrl || '').trim();
  if (imageUrl && !imageUrlPattern.test(imageUrl)) {
    return `Question ${number}: the image link must start with http:// or https://`;
  }
  const type = typeOf(q);
  const options = q.options || [];
  if (type === TYPE_ANSWER) {
    const answers = options.filter((o) => o.optionText.trim());
    if (answers.length === 0) return `Question ${number} needs at least one accepted answer.`;
    if (answers.length !== options.length) return `Question ${number} has an empty accepted answer.`;
    return '';
  }
  if (type === TRUE_FALSE) {
    if (options.filter((o) => o.isCorrect).length !== 1) {
      return `Question ${number}: pick True or False as the correct answer.`;
    }
    return '';
  }
  if (options.some((o) => !o.optionText.trim())) return `Question ${number} has an empty option.`;
  if (options.filter((o) => o.isCorrect).length !== 1) {
    return `Question ${number} needs exactly one correct answer selected.`;
  }
  return '';
}

// Team colours for team mode: colour AND name, so it never relies on colour alone.
export const TEAMS = [
  { name: 'Coral', dot: 'bg-coral', text: 'text-coral', border: 'border-coral', soft: 'bg-coral/10' },
  { name: 'Cyan', dot: 'bg-cyan', text: 'text-cyan', border: 'border-cyan', soft: 'bg-cyan/10' },
  { name: 'Amber', dot: 'bg-amber', text: 'text-amber', border: 'border-amber', soft: 'bg-amber/10' },
  { name: 'Violet', dot: 'bg-violet', text: 'text-violet', border: 'border-violet', soft: 'bg-violet/10' },
];

export function teamOf(index) {
  return index == null ? null : TEAMS[index % TEAMS.length];
}