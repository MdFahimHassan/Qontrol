import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Routes, Route } from 'react-router-dom';

vi.mock('../services/quizService', () => ({
  quizService: { createQuiz: vi.fn(), updateQuiz: vi.fn(), getQuizById: vi.fn() },
}));

import { quizService } from '../services/quizService';
import QuizBuilderPage from './QuizBuilderPage';

function renderPage() {
  return render(
    <MemoryRouter initialEntries={['/quiz/new']}>
      <Routes>
        <Route path="/quiz/new" element={<QuizBuilderPage />} />
        <Route path="/dashboard" element={<p>Dashboard page</p>} />
      </Routes>
    </MemoryRouter>
  );
}

async function buildOneQuestion(user, imageUrl) {
  await user.type(screen.getByLabelText('Quiz Title'), 'Geo quiz');
  await user.click(screen.getByRole('button', { name: /add question/i }));
  await user.type(screen.getByLabelText('Question Text'), 'Capital of France?');
  if (imageUrl) await user.type(screen.getByLabelText(/image url/i), imageUrl);
  const optionBoxes = screen.getAllByPlaceholderText(/option/i);
  // Every option box is required, so fill all four.
  for (const [i, text] of ['Paris', 'Rome', 'Madrid', 'Berlin'].entries()) {
    await user.type(optionBoxes[i], text);
  }
  await user.click(screen.getAllByRole('radio')[0]);
}

describe('QuizBuilderPage', () => {
  beforeEach(() => vi.clearAllMocks());

  it('sends a blank image field as null, and a filled one trimmed', async () => {
    quizService.createQuiz.mockResolvedValue({});
    const user = userEvent.setup();
    renderPage();
    await buildOneQuestion(user, '  https://x.test/map.png  ');
    await user.click(screen.getByRole('button', { name: /save quiz/i }));

    await waitFor(() => expect(quizService.createQuiz).toHaveBeenCalled());
    const payload = quizService.createQuiz.mock.calls[0][0];
    expect(payload.questions[0].imageUrl).toBe('https://x.test/map.png');
  });

  it('sends null when no image was given', async () => {
    quizService.createQuiz.mockResolvedValue({});
    const user = userEvent.setup();
    renderPage();
    await buildOneQuestion(user, '');
    await user.click(screen.getByRole('button', { name: /save quiz/i }));

    await waitFor(() => expect(quizService.createQuiz).toHaveBeenCalled());
    expect(quizService.createQuiz.mock.calls[0][0].questions[0].imageUrl).toBeNull();
    expect(await screen.findByText('Dashboard page')).toBeInTheDocument();
  });

  it('shows a friendly message when saving times out', async () => {
    quizService.createQuiz.mockRejectedValue({ code: 'ECONNABORTED' });
    const user = userEvent.setup();
    renderPage();
    await buildOneQuestion(user, '');
    await user.click(screen.getByRole('button', { name: /save quiz/i }));
    expect(await screen.findByText(/took too long/i)).toBeInTheDocument();
  });
});