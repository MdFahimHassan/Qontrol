import { describe, it, expect, vi } from 'vitest';
import { render, screen, fireEvent } from '@testing-library/react';
import QuestionEditor, { IMAGE_URL_PATTERN } from './QuestionEditor';

const baseQuestion = () => ({
  questionText: 'Capital of France?',
  imageUrl: '',
  timeLimitSeconds: 20,
  points: 1000,
  options: [
    { optionText: 'Paris', isCorrect: true },
    { optionText: 'Rome', isCorrect: false },
  ],
});

describe('QuestionEditor image field', () => {
  it('reports changes to the image URL', () => {
    const onChange = vi.fn();
    render(<QuestionEditor question={baseQuestion()} qIndex={2} onChange={onChange} onRemove={() => {}} />);
    fireEvent.change(screen.getByLabelText(/image url/i), { target: { value: 'https://x.test/a.png' } });
    expect(onChange).toHaveBeenCalledWith(2, 'imageUrl', 'https://x.test/a.png');
  });

  it('copes with a quiz loaded from the server where imageUrl is null', () => {
    render(<QuestionEditor question={{ ...baseQuestion(), imageUrl: null }} qIndex={0} onChange={() => {}} onRemove={() => {}} />);
    expect(screen.getByLabelText(/image url/i)).toHaveValue('');
  });

  it('flags links that do not start with http(s)', () => {
    render(<QuestionEditor question={{ ...baseQuestion(), imageUrl: 'ftp://nope' }} qIndex={0} onChange={() => {}} onRemove={() => {}} />);
    expect(screen.getByText(/must start with http/i)).toBeInTheDocument();
  });

  it('tells the host when the image cannot be loaded', () => {
    render(<QuestionEditor question={{ ...baseQuestion(), imageUrl: 'https://x.test/broken.png' }} qIndex={0} onChange={() => {}} onRemove={() => {}} />);
    fireEvent.error(screen.getByAltText(/preview of the question image/i));
    expect(screen.getByRole('status')).toHaveTextContent(/couldn't load that image/i);
  });

  it('uses the same rule as the backend', () => {
    expect(IMAGE_URL_PATTERN.test('https://a.test/x.png')).toBe(true);
    expect(IMAGE_URL_PATTERN.test('http://a.test/x.png')).toBe(true);
    expect(IMAGE_URL_PATTERN.test('javascript:alert(1)')).toBe(false);
    expect(IMAGE_URL_PATTERN.test('https://a.test/with space')).toBe(false);
  });
});

describe('QuestionEditor question types', () => {
  it('switching to true/false swaps in the two fixed options', async () => {
    const { default: Editor } = await import('./QuestionEditor');
    const { render, screen } = await import('@testing-library/react');
    const { default: userEvent } = await import('@testing-library/user-event');
    const { newQuestion } = await import('../../utils/questionTypes');
    const onChange = vi.fn();
    render(<Editor question={newQuestion()} qIndex={0} onChange={onChange} onRemove={() => {}} />);
    await userEvent.selectOptions(screen.getByLabelText(/question type/i), 'TRUE_FALSE');
    expect(onChange).toHaveBeenCalledWith(0, 'type', 'TRUE_FALSE');
    const opts = onChange.mock.calls.find((c) => c[1] === 'options')[2];
    expect(opts.map((o) => o.optionText)).toEqual(['True', 'False']);
  });
});