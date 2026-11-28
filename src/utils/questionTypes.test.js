import { describe, it, expect } from 'vitest';
import {
  MULTIPLE_CHOICE, TRUE_FALSE, TYPE_ANSWER,
  convertOptions, newQuestion, questionProblem, typeOf, teamOf,
} from './questionTypes';

const URL_RE = /^https?:\/\/\S+$/;

describe('questionTypes', () => {
  it('treats a missing type as multiple choice', () => {
    expect(typeOf({})).toBe(MULTIPLE_CHOICE);
  });

  it('starts a new question with four blank options', () => {
    const q = newQuestion();
    expect(q.options).toHaveLength(4);
    expect(newQuestion(TRUE_FALSE).options.map((o) => o.optionText)).toEqual(['True', 'False']);
  });

  it('keeps the correct answer when switching to type-the-answer', () => {
    const q = { type: MULTIPLE_CHOICE, options: [
      { optionText: 'Paris', isCorrect: true }, { optionText: 'Rome', isCorrect: false },
    ] };
    expect(convertOptions(q, TYPE_ANSWER)).toEqual([{ optionText: 'Paris', isCorrect: true }]);
  });

  it('returns the same options when the type did not change', () => {
    const q = { type: TRUE_FALSE, options: [{ optionText: 'True', isCorrect: true }] };
    expect(convertOptions(q, TRUE_FALSE)).toBe(q.options);
  });

  it('pads true/false back to four options', () => {
    const q = { type: TRUE_FALSE, options: [
      { optionText: 'True', isCorrect: true }, { optionText: 'False', isCorrect: false },
    ] };
    expect(convertOptions(q, MULTIPLE_CHOICE)).toHaveLength(4);
  });

  it('validates each type', () => {
    const base = { questionText: 'Q', imageUrl: '' };
    expect(questionProblem({ ...base, questionText: ' ' }, 1, URL_RE)).toMatch(/needs some text/);
    expect(questionProblem({ ...base, type: TYPE_ANSWER, options: [{ optionText: '', isCorrect: true }] }, 2, URL_RE))
      .toMatch(/accepted answer/);
    expect(questionProblem({ ...base, type: TYPE_ANSWER, options: [{ optionText: 'x', isCorrect: true }] }, 2, URL_RE)).toBe('');
    expect(questionProblem({ ...base, type: TRUE_FALSE, options: newQuestion(TRUE_FALSE).options }, 3, URL_RE))
      .toMatch(/True or False/);
    expect(questionProblem({ ...base, options: newQuestion().options }, 4, URL_RE)).toMatch(/empty option/);
  });

  it('maps team indexes to colours and null to nothing', () => {
    expect(teamOf(null)).toBeNull();
    expect(teamOf(0).name).toBe('Coral');
  });
});