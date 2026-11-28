# Qontrol live-game protocol

Transport: **STOMP over SockJS** at `{API}/ws` (e.g. `http://localhost:8080/ws`).

| Direction | Destination | Who |
|---|---|---|
| client → server | `/app/game/{roomCode}/<action>` | see actions below |
| server → everyone in room | `/topic/room/{roomCode}` | all subscribers |
| server → one client | `/user/queue/<name>` | only the sender / target |

## Auth
* **Host**: send `Authorization: Bearer <jwt>` as a STOMP **connect header**. An invalid/expired
  token makes the CONNECT fail (re-login). Host actions check that the JWT user owns the room.
* **Player**: connect with no header. No account needed.

## Order of operations (important)
1. Host: `POST /api/games {quizId}` → `{ roomCode, quizTitle, questionCount }`
2. Anyone: `GET /api/games/{roomCode}/status` (public) → `{ state, playerCount, quizTitle }` — use on the join screen.
3. Connect STOMP, then **subscribe first**, *then* send (the web client also waits ~150 ms and resends `join`/`sync` until answered, because frames can overtake each other on the server; both are idempotent):
   `/topic/room/{code}`, `/user/queue/join`, `/user/queue/sync`, `/user/queue/errors`,
   `/user/queue/answer-ack`, `/user/queue/answer-result`, `/user/queue/kicked`.
   (Private replies are only delivered to subscriptions that already exist.)
4. Send `/app/game/{code}/sync` right after subscribing — returns the current state, so refresh / reconnect just works.

## Client → server actions
| Action | Body | Who | Notes |
|---|---|---|---|
| `join` | `{ nickname, reconnectToken? }` | player | pass the saved `reconnectToken` to rejoin mid-game |
| `answer` | `{ questionIndex, optionIndex }` | player | one answer per question |
| `sync` | – | anyone | replies on `/user/queue/sync` |
| `start` | – | host | needs ≥1 player |
| `reveal` | – | host | end the question early |
| `next` | – | host | after a reveal: next question, or final results |
| `kick` | `{ playerId }` | host | lobby only |
| `end` | – | host | cancels the room for everybody |

## Broadcast events (`/topic/room/{code}`) — envelope `{ type, data }`
State flow: `LOBBY → QUESTION → REVEAL → (QUESTION → REVEAL)* → FINISHED`

| type | data |
|---|---|
| `LOBBY_UPDATE` | `{ roomCode, quizTitle, players:[{id,nickname,connected}] }` |
| `QUESTION` | `{ questionIndex, totalQuestions, text, imageUrl, options:[{index,text}], timeLimitSeconds, points, startedAtMs, endsAtMs, serverNowMs }` — **never** includes the correct answer |
| `ANSWER_COUNT` | `{ questionIndex, answered, totalPlayers }` |
| `REVEAL` | `{ questionIndex, correctOptionIndex, optionCounts:[n…], leaderboard:[top 5], last }` |
| `FINISHED` | `{ quizTitle, totalQuestions, leaderboard:[all players] }` |
| `HOST_STATUS` | `{ connected }` — the host's connection dropped (`false`) or came back (`true`). Not part of the game timeline: it never replaces the current screen, it only toggles a "host is away" notice |
| `CANCELLED` | `{ reason }` |

Leaderboard entry: `{ rank, playerId, nickname, score, gained, correctCount }` (ties share a rank).

**Countdown**: compute `offset = serverNowMs - Date.now()` once, then show `endsAtMs - (Date.now() + offset)`.
The server owns the real clock and auto-reveals ~0.5 s after `endsAtMs`.

## Private messages (`/user/queue/...`)
| queue | data |
|---|---|
| `join` | `{ roomCode, playerId, reconnectToken, nickname }` — **store `reconnectToken`** (sessionStorage) |
| `answer-ack` | `{ questionIndex }` — "answer received" (does not say if it was right) |
| `answer-result` | `{ questionIndex, answered, correct, pointsAwarded, totalScore, rank }` — sent at reveal |
| `sync` | `{ role: HOST\|PLAYER\|SPECTATOR, hostConnected, me, event, lastResult, answeredOption, question, serverNowMs }` — `event` is the latest broadcast; `question` is the question on screen (so a refresh during REVEAL can redraw it); `answeredOption` is the option this player picked, during QUESTION and REVEAL |
| `kicked` | `{ code, message }` |
| `errors` | `{ code, message }` |

Error codes: `ROOM_NOT_FOUND, INVALID_NICKNAME, NICKNAME_TAKEN, ROOM_FULL, GAME_IN_PROGRESS, ALREADY_JOINED,
REJOIN_FAILED, NOT_IN_GAME, NOT_HOST, INVALID_STATE, NO_PLAYERS, ANSWER_CLOSED, STALE_QUESTION,
ALREADY_ANSWERED, INVALID_OPTION, INVALID_MESSAGE`

## Scoring
`points = base × (1 − (elapsed / timeLimit) / 2)` → full points if instant, half points at the buzzer, 0 if wrong.
Computed on the server from its own clock. Scores are applied at reveal, not when the answer is received.

## Question types
Every question has a `type`: `MULTIPLE_CHOICE` (2-6 options), `TRUE_FALSE` (exactly 2 options) or `TYPE_ANSWER`.
* `QUESTION` data carries `type`. For `TYPE_ANSWER` its `options` list is **empty**: the stored options are the
  accepted answers and are never sent before the reveal.
* Answer messages (`/app/game/{code}/answer`): choice questions send `{ questionIndex, optionIndex }`;
  type-the-answer sends `{ questionIndex, text }` (max 100 chars). Matching ignores case, accents, extra spaces and
  punctuation at the ends.
* `REVEAL` data now also has `type`, `correctAnswers` (accepted answers, `TYPE_ANSWER` only), `answeredCount`,
  `correctCount`. For `TYPE_ANSWER`, `correctOptionIndex` is `-1` and `optionCounts` is `[]`.
* `sync` also returns `answeredText` (what the player typed).
* New error codes: `INVALID_ANSWER` (blank / too long), `PAUSED`.

## Host controls (`/app/game/{code}/...`)
| destination | effect |
|---|---|
| `pause` | During a question: freezes the clock and blocks answers. Broadcasts `PAUSED` `{ questionIndex, remainingMs }`. Idempotent. |
| `resume` | Restarts the clock with the time that was left. Re-broadcasts `QUESTION` (same `questionIndex`, new `startedAtMs`/`endsAtMs`). Idempotent. |
| `skip` | During a question (paused or not): discards it, nobody scores, moves on (or finishes after the last question). |

`reveal` still works while paused. The auto-reveal timer does not run while paused.

## Post-game analytics
`FINISHED` data now has `questionStats`: one `{ questionIndex, text, type, skipped, answered, correct, totalPlayers,
avgResponseMs, correctAnswer }` per question. Aggregates only, no player names.

## Team mode
`POST /api/games` takes an optional `teamCount` (2-4; anything else = solo play). The response echoes `teamCount`.
* Players are auto-assigned to the smallest team when they join and keep it on reconnect (`JoinAck.teamIndex`,
  `PlayerInfo.teamIndex`, `LeaderboardEntry.teamIndex`; all `null` in solo games). `LOBBY_UPDATE` has `teamCount`.
* `REVEAL` and `FINISHED` carry `teams`: `[{ rank, teamIndex, score, gained, memberCount }]`, ranked by the
  **average** score of a team's players (so a team with one extra player has no edge). Empty in solo games.

## Public library (REST)
| route | |
|---|---|
| `GET /api/quizzes/public?search=&page=0&size=12` | `{ items: [{ id, title, description, authorUsername, questionCount, createdAt }], page, totalPages, totalItems }`. Summaries only: never questions or answers. `size` is capped at 24. |
| `PATCH /api/quizzes/{id}/visibility` | body `{ "isPublic": true }`, owner only |
| `POST /api/quizzes/{id}/copy` | copies a public (or your own) quiz into your account as a private quiz. 404 for someone else's private quiz. Max 100 quizzes per user. |

## Known limits (v1)
* With `GAME_STORE=memory` (default) state is in memory: restarting the backend drops live games, and only a single backend instance can run. `GAME_STORE=redis` lifts both limits (see below).
* If the host disconnects mid-game, players get `HOST_STATUS {connected:false}`. A running question still closes on time, but the game waits at the next reveal until the host reconnects and `sync`s (players then get `HOST_STATUS {connected:true}`). If the host is gone for more than 10 minutes the room is closed with `CANCELLED`.

## Where the game lives (server side)

The wire protocol above does not change with the storage mode. Server side, a game is either kept
in memory (`GAME_STORE=memory`, one instance) or saved to Redis after every change
(`GAME_STORE=redis`). In Redis mode every message in this document is published to the Redis
channel `qontrol:out` and delivered to browsers by whichever instance they are connected to, so
clients cannot tell which instance a message came from. Sending order is preserved.