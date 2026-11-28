import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';

vi.mock('../services/quizService', () => ({
  quizService: { getPublicQuizzes: vi.fn(), copyQuiz: vi.fn() },
}));
vi.mock('../services/gameService', () => ({ gameService: { createGame: vi.fn() } }));
vi.mock('../hooks/useAuth', () => ({ useAuth: () => ({ user: { username: 'me' } }) }));

import { quizService } from '../services/quizService';
import LibraryPage from './LibraryPage';

const page = (items, totalPages = 1) => ({ items, page: 0, totalPages, totalItems: items.length });
const quiz = (id, title, author = 'sam') => ({ id, title, description: '', authorUsername: author, questionCount: 3 });

beforeEach(() => vi.clearAllMocks());

describe('LibraryPage', () => {
  it('lists quizzes and marks your own', async () => {
    quizService.getPublicQuizzes.mockResolvedValue(page([quiz(1, 'Capitals'), quiz(2, 'Mine', 'me')]));
    render(<MemoryRouter><LibraryPage /></MemoryRouter>);
    expect(await screen.findByText('Capitals')).toBeInTheDocument();
    expect(screen.getByText(/This is your quiz/)).toBeInTheDocument();
    expect(screen.getAllByRole('button', { name: /copy & host/i })).toHaveLength(1);
  });

  it('searches after a pause in typing', async () => {
    quizService.getPublicQuizzes.mockResolvedValue(page([]));
    render(<MemoryRouter><LibraryPage /></MemoryRouter>);
    await screen.findByText(/No public quizzes yet/);
    await userEvent.type(screen.getByLabelText(/search the library/i), 'geo');
    await waitFor(() =>
      expect(quizService.getPublicQuizzes).toHaveBeenLastCalledWith({ search: 'geo', page: 0, size: 12 })
    );
    expect(await screen.findByText(/Nothing matches "geo"/)).toBeInTheDocument();
  });

  it('shows an error when loading fails', async () => {
    quizService.getPublicQuizzes.mockRejectedValue(new Error('boom'));
    render(<MemoryRouter><LibraryPage /></MemoryRouter>);
    expect(await screen.findByRole('alert')).toBeInTheDocument();
  });
});