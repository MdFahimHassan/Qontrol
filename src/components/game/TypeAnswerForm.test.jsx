import { describe, it, expect, vi } from 'vitest';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import TypeAnswerForm from './TypeAnswerForm';
import QuestionBreakdown from './QuestionBreakdown';

describe('TypeAnswerForm', () => {
  it('submits the trimmed text and ignores blanks', async () => {
    const onSubmit = vi.fn();
    render(<TypeAnswerForm onSubmit={onSubmit} />);
    const box = screen.getByLabelText(/type your answer/i);
    await userEvent.type(box, '   {enter}');
    expect(onSubmit).not.toHaveBeenCalled();
    await userEvent.type(box, '  Paris  {enter}');
    expect(onSubmit).toHaveBeenCalledWith('Paris');
  });

  it('shows what was sent once locked in', () => {
    render(<TypeAnswerForm onSubmit={() => {}} submittedText="Rome" />);
    expect(screen.getByText('Rome')).toBeInTheDocument();
    expect(screen.queryByLabelText(/type your answer/i)).toBeNull();
  });
});

describe('QuestionBreakdown', () => {
  const stat = (i, correct, extra = {}) => ({ questionIndex: i, text: `Q${i}`, type: 'MULTIPLE_CHOICE', skipped: false, answered: 4, correct, totalPlayers: 4, avgResponseMs: 3000, ...extra });
  it('names the hardest and easiest question', () => {
    render(<QuestionBreakdown stats={[stat(0, 4), stat(1, 1)]} />);
    expect(screen.getByText(/Hardest: question 2 \(25% right\)/)).toBeInTheDocument();
    expect(screen.getByText(/Easiest: question 1/)).toBeInTheDocument();
  });
  it('renders nothing without stats', () => {
    const { container } = render(<QuestionBreakdown stats={[]} />);
    expect(container).toBeEmptyDOMElement();
  });
});