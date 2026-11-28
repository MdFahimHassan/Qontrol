import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router-dom';

// The pages read everything from useRoomSession; each test hands them a ready-made game state.
let game;
vi.mock('../hooks/useGameSocket', () => ({ useRoomSession: () => game }));
vi.mock('../utils/sound', async (importOriginal) => ({ ...(await importOriginal()), play: vi.fn() }));

import PlayerLobbyPage from './PlayerLobbyPage';
import PlayerGamePage from './PlayerGamePage';
import HostGamePage from './HostGamePage';

const question = {
  questionIndex: 0, totalQuestions: 3, text: 'Capital of France?', type: 'MULTIPLE_CHOICE', points: 1000,
  options: [{ index: 0, text: 'Paris' }, { index: 1, text: 'Rome' }, { index: 2, text: 'Oslo' }],
  timeLimitSeconds: 20, startedAtMs: Date.now(), endsAtMs: Date.now() + 20000, serverNowMs: Date.now(),
};
const reveal = {
  questionIndex: 0, correctOptionIndex: 0, optionCounts: [3, 1, 0], last: false, teams: [],
  leaderboard: [{ rank: 1, playerId: 'p1', nickname: 'Ann', score: 900, gained: 900, correctCount: 1 }],
};

function baseGame(overrides = {}) {
  return {
    ready: true, mine: true, connection: 'connected', fatal: false, error: null, hostConnected: true,
    roomCode: 'ROOM', quizTitle: 'Geography', playerCount: 4, players: [], teamCount: 0,
    me: { playerId: 'p1', nickname: 'Ann', teamIndex: null },
    phase: 'QUESTION', question, reveal: null, paused: null, answerCount: { questionIndex: 0, answered: 1, totalPlayers: 4 },
    myChoice: null, myResult: null, myScore: 0, clockOffset: 0,
    submitAnswer: vi.fn(), submitTextAnswer: vi.fn(), clearError: vi.fn(), leave: vi.fn(),
    pauseGame: vi.fn(), resumeGame: vi.fn(), skipQuestion: vi.fn(), revealNow: vi.fn(), nextQuestion: vi.fn(),
    ...overrides,
  };
}

function renderAt(path, element, route) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        <Route path={route} element={element} />
      </Routes>
    </MemoryRouter>
  );
}
const asPlayer = () => renderAt('/play/ROOM/live', <PlayerGamePage />, '/play/:roomCode/live');
const asHost = () => renderAt('/host/ROOM/live', <HostGamePage />, '/host/:roomCode/live');

beforeEach(() => {
  game = baseGame();
});

describe('player screen', () => {
  it('shows the question and sends the tapped answer', async () => {
    asPlayer();
    expect(screen.getByText('Capital of France?')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: /rome/i }));
    expect(game.submitAnswer).toHaveBeenCalledWith(1);
  });

  it('locks the tiles once an answer is in', () => {
    game = baseGame({ myChoice: { optionIndex: 1, text: null, acked: true } });
    asPlayer();
    expect(screen.getByText(/answer locked in/i)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /paris/i })).toBeDisabled();
  });

  it('cannot answer while the host has paused', () => {
    game = baseGame({ paused: { remainingMs: 8000 } });
    asPlayer();
    expect(screen.getByText(/host paused the game/i)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /paris/i })).toBeDisabled();
  });

  it('warns when the host has lost connection, and only then', () => {
    const { unmount } = asPlayer();
    expect(screen.queryByText(/host lost connection/i)).not.toBeInTheDocument();
    unmount();
    game = baseGame({ hostConnected: false });
    asPlayer();
    expect(screen.getByText(/host lost connection/i)).toBeInTheDocument();
  });

  it('tells the player how they did after the reveal', () => {
    game = baseGame({
      phase: 'REVEAL', reveal, myChoice: { optionIndex: 0, text: null, acked: true }, myScore: 900,
      myResult: { questionIndex: 0, answered: true, correct: true, pointsAwarded: 900, totalScore: 900, rank: 1 },
    });
    asPlayer();
    expect(screen.getByText('Correct!')).toBeInTheDocument();
    expect(screen.getByText(/waiting for the host to continue/i)).toBeInTheDocument();
  });

  it('says so when time ran out without an answer', () => {
    game = baseGame({
      phase: 'REVEAL', reveal,
      myResult: { questionIndex: 0, answered: false, correct: false, pointsAwarded: 0, totalScore: 0, rank: 4 },
    });
    asPlayer();
    expect(screen.getByText('Time ran out')).toBeInTheDocument();
  });

  it('shows a loading screen until the first state arrives', () => {
    game = baseGame({ ready: false });
    asPlayer();
    expect(screen.queryByText('Capital of France?')).not.toBeInTheDocument();
  });
});

describe('player lobby', () => {
  it('shows the host-away notice while waiting', () => {
    game = baseGame({ phase: 'LOBBY', question: null, hostConnected: false });
    renderAt('/play/ROOM', <PlayerLobbyPage />, '/play/:roomCode');
    expect(screen.getByText(/host lost connection/i)).toBeInTheDocument();
    expect(screen.getByText(/ann/i)).toBeInTheDocument();
  });
});

describe('host screen', () => {
  it('shows progress and the host controls while a question is open', async () => {
    asHost();
    expect(screen.getByText('1 of 4 answered')).toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Pause' }));
    expect(game.pauseGame).toHaveBeenCalled();
    await userEvent.click(screen.getByRole('button', { name: /show answer now/i }));
    expect(game.revealNow).toHaveBeenCalled();
  });

  it('offers Resume while paused', async () => {
    game = baseGame({ paused: { remainingMs: 5000 } });
    asHost();
    expect(screen.getByText(/players can't answer until you resume/i)).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Resume' }));
    expect(game.resumeGame).toHaveBeenCalled();
  });

  it('asks before skipping a question', async () => {
    asHost();
    await userEvent.click(screen.getByRole('button', { name: /skip question/i }));
    expect(game.skipQuestion).not.toHaveBeenCalled(); // not until confirmed
    // the confirm button of the dialog is the last "Skip question" button on the page
    await userEvent.click(screen.getAllByRole('button', { name: /skip question/i }).at(-1));
    expect(game.skipQuestion).toHaveBeenCalled();
  });

  it('moves on from the reveal, and says "final results" on the last question', async () => {
    game = baseGame({ phase: 'REVEAL', reveal });
    const { unmount } = asHost();
    await userEvent.click(screen.getByRole('button', { name: 'Next question' }));
    expect(game.nextQuestion).toHaveBeenCalled();
    unmount();

    game = baseGame({ phase: 'REVEAL', reveal: { ...reveal, last: true } });
    asHost();
    expect(screen.getByRole('button', { name: /see final results/i })).toBeInTheDocument();
  });
});