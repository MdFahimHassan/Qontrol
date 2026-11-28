import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { createGameClient, loadPlayerSession } from './gameClient';
import { gameReducer, initialGameState } from '../context/gameReducer';

// A stand-in for the STOMP connection: records what is sent, lets a test play the server.
function fakeSocket() {
  const subs = {};
  const published = [];
  const client = {
    connected: true,
    subscribe: (destination, handler) => {
      subs[destination] = handler;
      return { unsubscribe() {} };
    },
    publish: (frame) => published.push({ destination: frame.destination, body: frame.body ? JSON.parse(frame.body) : undefined }),
    deactivate: vi.fn(),
  };
  const socket = {
    client,
    subs,
    published,
    options: null,
    factory(options) {
      socket.options = options;
      return client;
    },
    connect: () => socket.options.onConnect(client),
    drop: () => socket.options.onClose(),
    // what the server says to this browser
    say: (destination, body) => subs[destination]({ body: JSON.stringify(body) }),
    sentTo: (suffix) => published.filter((p) => p.destination.endsWith(suffix)),
  };
  return socket;
}

function setup() {
  const socket = fakeSocket();
  let state = initialGameState;
  const client = createGameClient({
    dispatch: (action) => {
      state = gameReducer(state, action);
    },
    getState: () => state,
    socketFactory: socket.factory,
  });
  return { socket, client, state: () => state };
}

const lobby = { type: 'LOBBY_UPDATE', data: { roomCode: 'ROOM', quizTitle: 'Quiz', players: [], teamCount: 0 } };
const question = {
  questionIndex: 0, totalQuestions: 2, text: 'Q?', type: 'MULTIPLE_CHOICE', points: 1000,
  options: [{ index: 0, text: 'a' }, { index: 1, text: 'b' }], timeLimitSeconds: 20,
  startedAtMs: 1000, endsAtMs: 21000, serverNowMs: 1000,
};
const playerSync = (event, extra = {}) => ({ role: 'PLAYER', me: { playerId: 'p1', nickname: 'Ann', reconnectToken: 't1' }, event, serverNowMs: 1000, ...extra });

// Gets a player all the way into a room, optionally with a question on screen.
async function playerInQuestion() {
  const t = setup();
  const joined = t.client.joinRoom('ROOM', 'Ann');
  t.socket.connect();
  await vi.advanceTimersByTimeAsync(150);
  t.socket.say('/user/queue/join', { roomCode: 'ROOM', playerId: 'p1', nickname: 'Ann', reconnectToken: 't1' });
  await vi.advanceTimersByTimeAsync(0);
  t.socket.say('/user/queue/sync', playerSync({ type: 'QUESTION', data: question }));
  await joined;
  t.socket.published.length = 0;
  return t;
}

beforeEach(() => {
  vi.useFakeTimers();
  sessionStorage.clear();
});
afterEach(() => vi.useRealTimers());

describe('gameClient: host', () => {
  it('connects, asks for the current state and becomes ready', async () => {
    const t = setup();
    const entered = t.client.enterAsHost('ROOM', 'jwt');
    expect(t.socket.options.token).toBe('jwt');
    t.socket.connect();
    await vi.advanceTimersByTimeAsync(150);

    expect(t.socket.sentTo('/app/game/ROOM/sync')).toHaveLength(1);
    expect(t.socket.sentTo('/join')).toHaveLength(0); // hosts never join

    t.socket.say('/user/queue/sync', { role: 'HOST', event: lobby, serverNowMs: 1000 });
    await expect(entered).resolves.toEqual({ role: 'HOST' });
    expect(t.state().connection).toBe('connected');
    expect(t.state().phase).toBe('LOBBY');
  });

  it('refuses a room that belongs to another host', async () => {
    const t = setup();
    const entered = t.client.enterAsHost('ROOM', 'jwt');
    t.socket.connect();
    await vi.advanceTimersByTimeAsync(150);
    t.socket.say('/user/queue/sync', { role: 'SPECTATOR', event: lobby, serverNowMs: 1000 });
    await expect(entered).rejects.toMatchObject({ code: 'NOT_HOST' });
    expect(t.state().fatal).toBe(true);
  });

  it('only sends host actions once the room is ready', async () => {
    const t = setup();
    t.client.enterAsHost('ROOM', 'jwt');
    t.socket.connect();
    expect(t.client.startGame()).toBe(false); // still handshaking
    await vi.advanceTimersByTimeAsync(150);
    t.socket.say('/user/queue/sync', { role: 'HOST', event: lobby, serverNowMs: 1000 });

    expect(t.client.startGame()).toBe(true);
    t.client.pauseGame();
    t.client.kickPlayer('p9');
    expect(t.socket.sentTo('/start')).toHaveLength(1);
    expect(t.socket.sentTo('/pause')).toHaveLength(1);
    expect(t.socket.sentTo('/kick')[0].body).toEqual({ playerId: 'p9' });
  });
});

describe('gameClient: player handshake', () => {
  it('joins, stores the reconnect ticket, then syncs', async () => {
    const t = setup();
    const joined = t.client.joinRoom('ROOM', 'Ann');
    t.socket.connect();
    await vi.advanceTimersByTimeAsync(150);

    expect(t.socket.sentTo('/join')[0].body).toEqual({ nickname: 'Ann', reconnectToken: null });

    t.socket.say('/user/queue/join', { roomCode: 'ROOM', playerId: 'p1', nickname: 'Ann', reconnectToken: 'secret' });
    await vi.advanceTimersByTimeAsync(0);
    expect(loadPlayerSession()).toMatchObject({ roomCode: 'ROOM', reconnectToken: 'secret', nickname: 'Ann' });
    expect(t.socket.sentTo('/sync')).toHaveLength(1);

    t.socket.say('/user/queue/sync', playerSync(lobby));
    await expect(joined).resolves.toEqual({ role: 'PLAYER' });
    expect(t.state().me.playerId).toBe('p1');
  });

  it('resends join while the server stays silent, then gives up', async () => {
    const t = setup();
    const joined = t.client.joinRoom('ROOM', 'Ann');
    joined.catch(() => {});
    t.socket.connect();
    await vi.advanceTimersByTimeAsync(150);
    expect(t.socket.sentTo('/join')).toHaveLength(1);
    await vi.advanceTimersByTimeAsync(1500);
    expect(t.socket.sentTo('/join')).toHaveLength(2);

    await vi.advanceTimersByTimeAsync(1500 * 6);
    await expect(joined).rejects.toMatchObject({ code: 'TIMEOUT' });
    expect(t.state().fatal).toBe(true);
    expect(t.socket.client.deactivate).toHaveBeenCalled();
  });

  it('rejoins with the saved token after a refresh', async () => {
    sessionStorage.setItem('qontrol-player-session',
      JSON.stringify({ roomCode: 'ROOM', nickname: 'Ann', reconnectToken: 'old', playerId: 'p1' }));
    const t = setup();
    t.client.resumePlayer('ROOM');
    t.socket.connect();
    await vi.advanceTimersByTimeAsync(150);
    expect(t.socket.sentTo('/join')[0].body).toEqual({ nickname: 'Ann', reconnectToken: 'old' });
  });

  it('has nothing to resume without a ticket for that room', async () => {
    const t = setup();
    await expect(t.client.resumePlayer('ROOM')).rejects.toMatchObject({ code: 'NO_SESSION' });
    sessionStorage.setItem('qontrol-player-session', JSON.stringify({ roomCode: 'OTHER', reconnectToken: 'x' }));
    await expect(t.client.resumePlayer('ROOM')).rejects.toMatchObject({ code: 'NO_SESSION' });
  });

  it('drops the ticket and ends the session when the room is gone', async () => {
    sessionStorage.setItem('qontrol-player-session',
      JSON.stringify({ roomCode: 'ROOM', nickname: 'Ann', reconnectToken: 'old', playerId: 'p1' }));
    const t = setup();
    const joined = t.client.joinRoom('ROOM', 'Ann');
    joined.catch(() => {});
    t.socket.connect();
    await vi.advanceTimersByTimeAsync(150);
    t.socket.say('/user/queue/errors', { code: 'ROOM_NOT_FOUND', message: 'No game found with that code' });

    await expect(joined).rejects.toMatchObject({ code: 'ROOM_NOT_FOUND' });
    expect(loadPlayerSession()).toBeNull();
    expect(t.state().fatal).toBe(true);
    expect(t.state().error.code).toBe('ROOM_NOT_FOUND');
  });

  it('is told when it was kicked', async () => {
    const t = await playerInQuestion();
    t.socket.say('/user/queue/kicked', {});
    expect(t.state().phase).toBe('KICKED');
    expect(loadPlayerSession()).toBeNull();
  });
});

describe('gameClient: answering', () => {
  it('sends one answer per question', async () => {
    const t = await playerInQuestion();
    expect(t.client.submitAnswer(1)).toBe(true);
    expect(t.socket.sentTo('/answer')[0].body).toEqual({ questionIndex: 0, optionIndex: 1 });
    expect(t.state().myChoice).toMatchObject({ optionIndex: 1, acked: false });

    expect(t.client.submitAnswer(0)).toBe(false); // second tap is ignored
    expect(t.socket.sentTo('/answer')).toHaveLength(1);

    t.socket.say('/user/queue/answer-ack', { questionIndex: 0 });
    expect(t.state().myChoice.acked).toBe(true);
  });

  it('trims typed answers', async () => {
    const t = await playerInQuestion();
    t.client.submitTextAnswer('  Paris ');
    expect(t.socket.sentTo('/answer')[0].body).toEqual({ questionIndex: 0, text: 'Paris' });
  });

  it('lets the player try again when the server did not count the answer', async () => {
    const t = await playerInQuestion();
    t.client.submitAnswer(1);
    t.socket.say('/user/queue/errors', { code: 'PAUSED', message: 'The host paused the game' });

    expect(t.state().myChoice).toBeNull();
    expect(t.state().fatal).toBe(false);
    expect(t.state().error.code).toBe('PAUSED');
    expect(t.client.submitAnswer(1)).toBe(true);
  });

  it('keeps the answer the server already has', async () => {
    const t = await playerInQuestion();
    t.client.submitAnswer(1);
    t.socket.say('/user/queue/errors', { code: 'ALREADY_ANSWERED', message: 'You already answered' });
    expect(t.state().myChoice).toMatchObject({ optionIndex: 1 });
    expect(t.client.submitAnswer(0)).toBe(false);
  });

  it('will not answer while the clock is frozen or when there is no question', async () => {
    const t = await playerInQuestion();
    t.socket.say('/topic/room/ROOM', { type: 'PAUSED', data: { questionIndex: 0, remainingMs: 8000 } });
    expect(t.client.submitAnswer(1)).toBe(false);
    expect(t.socket.sentTo('/answer')).toHaveLength(0);
  });

  it('reports a dead connection instead of pretending the answer went out', async () => {
    const t = await playerInQuestion();
    t.socket.client.connected = false;
    expect(t.client.submitAnswer(1)).toBe(false);
    expect(t.state().myChoice).toBeNull();
    expect(t.state().error.code).toBe('OFFLINE');
  });

  it('receives the private result at the reveal', async () => {
    const t = await playerInQuestion();
    t.socket.say('/user/queue/answer-result', { questionIndex: 0, answered: true, correct: true, pointsAwarded: 900, totalScore: 900, rank: 1 });
    expect(t.state().myScore).toBe(900);
    expect(t.state().myRank).toBe(1);
  });
});

describe('gameClient: connection drops', () => {
  it('shows "reconnecting", then resubscribes and resyncs on its own', async () => {
    const t = await playerInQuestion();
    t.socket.drop();
    expect(t.state().connection).toBe('reconnecting');

    t.socket.connect(); // stompjs reconnected
    await vi.advanceTimersByTimeAsync(0);
    await vi.advanceTimersByTimeAsync(150);
    expect(t.socket.sentTo('/join')).toHaveLength(1); // players re-identify with their token
    expect(t.socket.sentTo('/join')[0].body.reconnectToken).toBe('t1');

    t.socket.say('/user/queue/join', { roomCode: 'ROOM', playerId: 'p1', nickname: 'Ann', reconnectToken: 't1' });
    await vi.advanceTimersByTimeAsync(0);
    t.socket.say('/user/queue/sync', playerSync({ type: 'QUESTION', data: question }));
    expect(t.state().connection).toBe('connected');
  });

  it('leaving wipes the state and closes the socket', async () => {
    const t = await playerInQuestion();
    t.client.leave();
    expect(t.state().roomCode).toBeNull();
    expect(t.socket.client.deactivate).toHaveBeenCalled();
    expect(loadPlayerSession()).toBeNull();
  });

  it('reuses the live session when the same room is entered twice', async () => {
    const t = setup();
    const first = t.client.enterAsHost('ROOM', 'jwt');
    const second = t.client.enterAsHost('ROOM', 'jwt');
    expect(second).toBe(first);
  });
});