import { describe, it, expect } from 'vitest';
import { gameReducer, initialGameState } from './gameReducer';

const question = { questionIndex: 0, totalQuestions: 2, text: 'Q', type: 'TYPE_ANSWER', options: [], timeLimitSeconds: 20, endsAtMs: 5000 };
const start = () => gameReducer(initialGameState, { type: 'SESSION_START', role: 'PLAYER', roomCode: 'ABCD' });

describe('gameReducer: milestone 5', () => {
  it('freezes on PAUSED and clears on the next QUESTION', () => {
    let s = gameReducer(start(), { type: 'EVENT', event: { type: 'QUESTION', data: question }, serverNowMs: 1000 });
    s = gameReducer(s, { type: 'EVENT', event: { type: 'PAUSED', data: { questionIndex: 0, remainingMs: 8000 } } });
    expect(s.phase).toBe('QUESTION');
    expect(s.paused).toEqual({ remainingMs: 8000 });
    s = gameReducer(s, { type: 'EVENT', event: { type: 'QUESTION', data: { ...question, endsAtMs: 9000 } }, serverNowMs: 2000 });
    expect(s.paused).toBeNull();
  });

  it('stores a typed answer and survives a sync', () => {
    let s = gameReducer(start(), { type: 'MY_ANSWER', text: 'paris' });
    expect(s.myChoice).toEqual({ optionIndex: null, text: 'paris', acked: false });
    s = gameReducer(start(), {
      type: 'SYNC',
      sync: { role: 'PLAYER', event: { type: 'QUESTION', data: question }, question, answeredText: 'rome', serverNowMs: 1000 },
    });
    expect(s.myChoice.text).toBe('rome');
    expect(s.myChoice.acked).toBe(true);
  });

  it('drops a rejected answer so the player can retry', () => {
    let s = gameReducer(start(), { type: 'MY_ANSWER', text: 'x' });
    expect(gameReducer(s, { type: 'ANSWER_REJECTED', code: 'INVALID_ANSWER' }).myChoice).toBeNull();
    expect(gameReducer(s, { type: 'ANSWER_REJECTED', code: 'ALREADY_ANSWERED' }).myChoice).not.toBeNull();
  });

  it('reads the team count from the lobby', () => {
    const s = gameReducer(start(), { type: 'EVENT', event: { type: 'LOBBY_UPDATE', data: { quizTitle: 'T', players: [], playerCount: 0, teamCount: 3 } } });
    expect(s.teamCount).toBe(3);
  });

  it('tracks the host dropping and coming back, and learns it from a sync', () => {
    let s = start();
    expect(s.hostConnected).toBe(true);
    s = gameReducer(s, { type: 'EVENT', event: { type: 'HOST_STATUS', data: { connected: false } } });
    expect(s.hostConnected).toBe(false);
    // a status message never disturbs where the game is
    expect(s.phase).toBeNull();
    s = gameReducer(s, { type: 'EVENT', event: { type: 'HOST_STATUS', data: { connected: true } } });
    expect(s.hostConnected).toBe(true);
    s = gameReducer(start(), { type: 'SYNC', sync: { role: 'PLAYER', event: null, hostConnected: false, serverNowMs: 1 } });
    expect(s.hostConnected).toBe(false);
    s = gameReducer(s, { type: 'SYNC', sync: { role: 'PLAYER', event: null, serverNowMs: 2 } });
    expect(s.hostConnected).toBe(true); // older servers do not send the field
  });
});