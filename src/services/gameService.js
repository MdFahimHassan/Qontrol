import api from './api';

// REST side of live games. Everything real-time goes through socketService.
export const gameService = {
  // Host: open a lobby for one of their quizzes -> { roomCode, quizTitle, questionCount, teamCount }
  // teamCount: 2-4 turns on team mode; leave it out for solo play.
  createGame: async (quizId, teamCount) => {
    const body = teamCount >= 2 ? { quizId, teamCount } : { quizId };
    const response = await api.post('/api/games', body);
    return response.data;
  },

  // Public: does this PIN exist, and is it still in the lobby? -> { state, playerCount, quizTitle }
  getStatus: async (roomCode) => {
    const response = await api.get(`/api/games/${roomCode}/status`);
    return response.data;
  },
};