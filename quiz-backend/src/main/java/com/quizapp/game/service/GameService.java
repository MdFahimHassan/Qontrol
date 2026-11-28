package com.quizapp.game.service;

import com.quizapp.dto.response.OptionResponse;
import com.quizapp.dto.response.QuestionResponse;
import com.quizapp.dto.response.QuizResponse;
import com.quizapp.entity.QuestionType;
import com.quizapp.entity.User;
import com.quizapp.game.GameDtos.AnswerAck;
import com.quizapp.game.GameDtos.AnswerCountData;
import com.quizapp.game.GameDtos.AnswerRequest;
import com.quizapp.game.GameDtos.AnswerResult;
import com.quizapp.game.GameDtos.CancelledData;
import com.quizapp.game.GameDtos.CreateGameResponse;
import com.quizapp.game.GameDtos.ErrorEvent;
import com.quizapp.game.GameDtos.FinishedData;
import com.quizapp.game.GameDtos.GameEvent;
import com.quizapp.game.GameDtos.GameStatusResponse;
import com.quizapp.game.GameDtos.HostStatusData;
import com.quizapp.game.GameDtos.JoinAck;
import com.quizapp.game.GameDtos.JoinRequest;
import com.quizapp.game.GameDtos.LeaderboardEntry;
import com.quizapp.game.GameDtos.LobbyData;
import com.quizapp.game.GameDtos.OptionData;
import com.quizapp.game.GameDtos.PausedData;
import com.quizapp.game.GameDtos.PlayerInfo;
import com.quizapp.game.GameDtos.QuestionData;
import com.quizapp.game.GameDtos.QuestionStats;
import com.quizapp.game.GameDtos.RevealData;
import com.quizapp.game.GameDtos.SyncData;
import com.quizapp.game.GameDtos.TeamEntry;
import com.quizapp.game.GameException;
import com.quizapp.game.model.GameOption;
import com.quizapp.game.model.GameQuestion;
import com.quizapp.game.model.GameSession;
import com.quizapp.game.model.GameState;
import com.quizapp.game.model.Player;
import com.quizapp.game.model.PlayerAnswer;
import com.quizapp.game.store.RedisGameBus;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

import java.security.Principal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * The live-game engine. The SERVER is the single source of truth:
 *  - it owns the clock (clients only display a countdown),
 *  - it computes scores,
 *  - it never sends the correct answer before the reveal phase.
 *
 * Concurrency: every mutation of a session happens inside registry.run / call, which hold the
 * game's lock. The scheduler thread (auto-reveal) and STOMP threads therefore never interleave,
 * and in Redis mode neither do different backend instances.
 */
@Service
public class GameService {

    private static final Logger log = LoggerFactory.getLogger(GameService.class);

    // Event types sent on /topic/room/{code}
    public static final String LOBBY_UPDATE = "LOBBY_UPDATE";
    public static final String QUESTION = "QUESTION";
    public static final String ANSWER_COUNT = "ANSWER_COUNT";
    public static final String PAUSED = "PAUSED";
    public static final String HOST_STATUS = "HOST_STATUS";
    public static final String REVEAL = "REVEAL";
    public static final String FINISHED = "FINISHED";
    public static final String CANCELLED = "CANCELLED";

    private static final int MAX_PLAYERS = 200;
    /** A host can have this many games open at once (stops one account from filling memory). */
    static final int MAX_GAMES_PER_HOST = 10;
    /** An empty lobby nobody has touched for this long is considered abandoned. */
    static final long ABANDONED_LOBBY_MS = TimeUnit.MINUTES.toMillis(1);
    private static final int REVEAL_LEADERBOARD_SIZE = 5;
    /** Network grace: an answer that arrives this long after the deadline still counts. */
    private static final long ANSWER_GRACE_MS = 500;
    private static final long IDLE_TIMEOUT_MS = TimeUnit.HOURS.toMillis(3);
    private static final long FINISHED_TIMEOUT_MS = TimeUnit.MINUTES.toMillis(30);
    /** A game whose host stays away this long is closed, so players are not left waiting forever. */
    static final long HOST_AWAY_TIMEOUT_MS = TimeUnit.MINUTES.toMillis(10);

    private final GameRegistry registry;
    private final SimpMessagingTemplate messaging;
    /** Redis mode only: carries messages to browsers connected to OTHER backend instances too. */
    private final RedisGameBus bus;
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2);
    /**
     * Question timers armed by THIS instance, by room code. Deliberately not stored in the game:
     * a timer cannot be saved to Redis. A timer that is out of date (the game moved on, was
     * paused, or its question got more time) does nothing, see expireIfDue.
     */
    private final ConcurrentHashMap<String, ScheduledFuture<?>> timers = new ConcurrentHashMap<>();

    /** Single-instance setup (and the unit tests): messages go straight to the local broker. */
    public GameService(GameRegistry registry, SimpMessagingTemplate messaging) {
        this.registry = registry;
        this.messaging = messaging;
        this.bus = null;
    }

    /** Multi-instance setup: messages go through Redis so every instance's browsers get them. */
    public GameService(GameRegistry registry, SimpMessagingTemplate messaging, RedisGameBus bus) {
        this.registry = registry;
        this.messaging = messaging;
        this.bus = bus;
    }

    @Autowired
    public GameService(GameRegistry registry, SimpMessagingTemplate messaging,
                       ObjectProvider<RedisGameBus> bus) {
        this(registry, messaging, bus.getIfAvailable());
    }

    @PostConstruct
    void startCleanupJob() {
        scheduler.scheduleWithFixedDelay(this::cleanupStaleGames, 1, 1, TimeUnit.MINUTES);
        // Redis mode: if the instance that opened a question died or restarted, close it anyway.
        scheduler.scheduleWithFixedDelay(this::recoverOverdueQuestions, 3, 3, TimeUnit.SECONDS);
    }

    @PreDestroy
    void shutdown() {
        scheduler.shutdownNow();
    }

    // =====================================================================
    // REST-facing
    // =====================================================================

    public CreateGameResponse createGame(QuizResponse quiz, User host) {
        return createGame(quiz, host, null);
    }

    /** teamCount: null / below 2 = solo play; 2-4 = team mode (see GameLogic.clampTeamCount). */
    public CreateGameResponse createGame(QuizResponse quiz, User host, Integer requestedTeamCount) {
        if (quiz.getQuestions() == null || quiz.getQuestions().isEmpty()) {
            throw new GameException("EMPTY_QUIZ", "This quiz has no questions yet");
        }
        List<GameQuestion> questions = new ArrayList<>();
        int number = 0;
        for (QuestionResponse q : quiz.getQuestions()) {
            questions.add(toGameQuestion(q, ++number));
        }

        removeAbandonedLobbies(host.getId());
        if (registry.codesOfHost(host.getId()).size() >= MAX_GAMES_PER_HOST) {
            throw new GameException("TOO_MANY_GAMES",
                    "You already have " + MAX_GAMES_PER_HOST + " games open. End one before starting another.");
        }

        final int teamCount = GameLogic.clampTeamCount(requestedTeamCount);
        GameSession created = registry.create(code ->
                new GameSession(code, host.getId(), quiz.getId(), quiz.getTitle(), questions, teamCount));
        final String roomCode = created.getRoomCode();
        registry.run(roomCode, session ->
                session.setLastEvent(new GameEvent(LOBBY_UPDATE, lobbyData(session))));
        log.info("Game {} created for quiz {} by user {}", roomCode, quiz.getId(), host.getId());
        return new CreateGameResponse(roomCode, quiz.getTitle(), questions.size(), teamCount);
    }

    /** Empty, untouched lobbies from a host's earlier clicks are dropped when they start a new game. */
    private void removeAbandonedLobbies(Long hostUserId) {
        long now = System.currentTimeMillis();
        for (String code : registry.codesOfHost(hostUserId)) {
            registry.runIfPresent(code, existing -> {
                if (isAbandonedLobby(existing, now)) {
                    registry.remove(code);
                }
            });
        }
    }

    static boolean isAbandonedLobby(GameSession session, long now) {
        return session.getState() == GameState.LOBBY
                && session.playerCount() == 0
                && now - session.getLastActivityMs() > ABANDONED_LOBBY_MS;
    }

    public GameStatusResponse status(String roomCode) {
        return registry.view(roomCode, session ->
                new GameStatusResponse(session.getRoomCode(), session.getState().name(),
                        session.getQuizTitle(), session.playerCount()));
    }

    private GameQuestion toGameQuestion(QuestionResponse q, int number) {
        QuestionType type = QuestionType.orDefault(q.getType());
        List<OptionResponse> source = q.getOptions() == null ? List.of() : q.getOptions();

        List<GameOption> options = new ArrayList<>();
        int correct = 0;
        for (int i = 0; i < source.size(); i++) {
            // Every stored option of a type-the-answer question is an accepted answer.
            boolean isCorrect = type == QuestionType.TYPE_ANSWER
                    || Boolean.TRUE.equals(source.get(i).getIsCorrect());
            if (isCorrect) correct++;
            options.add(new GameOption(i, source.get(i).getOptionText(), isCorrect));
        }

        if (type == QuestionType.TYPE_ANSWER) {
            if (options.isEmpty()) {
                throw new GameException("INVALID_QUIZ", "Question " + number
                        + " needs at least one accepted answer. Edit and re-save the quiz.");
            }
        } else if (options.size() < 2 || correct != 1
                || (type == QuestionType.TRUE_FALSE && options.size() != 2)) {
            throw new GameException("INVALID_QUIZ", "Question " + number
                    + " needs at least 2 options and exactly one correct answer. Edit and re-save the quiz.");
        }
        int limit = q.getTimeLimitSeconds() != null ? q.getTimeLimitSeconds() : 20;
        int points = q.getPoints() != null ? q.getPoints() : 1000;
        return new GameQuestion(q.getId(), q.getQuestionText(), q.getImageUrl(), type, limit, points,
                List.copyOf(options));
    }

    // =====================================================================
    // Player actions
    // =====================================================================

    public void join(String roomCode, String connId, JoinRequest request) {
        registry.run(roomCode, session -> {
            session.touch();

            // --- reconnect with the secret token we handed out earlier ---
            String token = request == null ? null : request.reconnectToken();
            if (token != null && !token.isBlank()) {
                Player existing = session.findPlayerByToken(token);
                if (existing != null) {
                    if (existing.getConnectionId() != null && !existing.getConnectionId().equals(connId)) {
                        registry.unbind(existing.getConnectionId());
                    }
                    existing.setConnectionId(connId);
                    existing.setConnected(true);
                    registry.bind(connId, roomCode);
                    sendPrivate(connId, "/queue/join", ack(session, existing));
                    if (session.getState() == GameState.LOBBY) {
                        broadcastLobby(session);
                    }
                    return;
                }
                if (session.getState() != GameState.LOBBY) {
                    throw new GameException("REJOIN_FAILED", "Could not rejoin this game");
                }
                // In the lobby a disconnected player is removed, so just fall through and join fresh.
            }

            // A retried join from the same connection just gets its ack again.
            Player already = session.findPlayerByConnection(connId);
            if (already != null) {
                sendPrivate(connId, "/queue/join", ack(session, already));
                return;
            }

            if (session.getState() != GameState.LOBBY) {
                throw new GameException("GAME_IN_PROGRESS", "This game has already started");
            }
            if (registry.roomOf(connId) != null) {
                throw new GameException("ALREADY_JOINED", "You are already in a game");
            }
            String nickname = GameLogic.normalizeNickname(request == null ? null : request.nickname());
            if (session.nicknameTaken(nickname)) {
                throw new GameException("NICKNAME_TAKEN", "That nickname is already taken");
            }
            if (session.playerCount() >= MAX_PLAYERS) {
                throw new GameException("ROOM_FULL", "This game is full");
            }

            Player player = new Player(shortId(), UUID.randomUUID().toString(), nickname, connId);
            if (session.isTeamMode()) {
                player.setTeamIndex(GameLogic.pickTeam(session.teamMemberCounts()));
            }
            session.addPlayer(player);
            registry.bind(connId, roomCode);

            sendPrivate(connId, "/queue/join", ack(session, player));
            broadcastLobby(session);
        });
    }

    public void submitAnswer(String roomCode, String connId, AnswerRequest request) {
        registry.run(roomCode, session -> {
            session.touch();
            Player player = session.findPlayerByConnection(connId);
            if (player == null) {
                throw new GameException("NOT_IN_GAME", "You are not a player in this game");
            }
            if (request == null) {
                throw new GameException("INVALID_MESSAGE", "Missing answer");
            }
            if (session.getState() != GameState.QUESTION) {
                throw new GameException("ANSWER_CLOSED", "No question is open right now");
            }
            if (session.isPaused()) {
                throw new GameException("PAUSED", "The host paused the game");
            }
            if (request.questionIndex() != session.getCurrentQuestionIndex()) {
                throw new GameException("STALE_QUESTION", "That question is already over");
            }
            if (session.getCurrentAnswers().containsKey(player.getId())) {
                throw new GameException("ALREADY_ANSWERED", "You already answered this question");
            }

            GameQuestion question = session.currentQuestion();
            int optionIndex = -1;
            String text = null;
            boolean correct;
            if (question.isTyped()) {
                text = GameLogic.cleanAnswerText(request.text());
                correct = GameLogic.matchesAnyAnswer(text, question.acceptedAnswers());
            } else {
                Integer chosen = request.optionIndex();
                if (chosen == null || chosen < 0 || chosen >= question.options().size()) {
                    throw new GameException("INVALID_OPTION", "That option does not exist");
                }
                optionIndex = chosen;
                correct = question.options().get(optionIndex).correct();
            }

            long now = System.currentTimeMillis();
            if (now > session.getQuestionEndsAtMs() + ANSWER_GRACE_MS) {
                throw new GameException("ANSWER_CLOSED", "Time is up");
            }

            long elapsed = Math.max(0L, now - session.getQuestionStartedAtMs());
            int points = correct
                    ? GameLogic.calculatePoints(question.points(), elapsed, question.timeLimitSeconds())
                    : 0;
            session.getCurrentAnswers().put(player.getId(),
                    new PlayerAnswer(optionIndex, text, elapsed, correct, points));

            // Only confirm "received" — never say whether it was right before the reveal.
            sendPrivate(connId, "/queue/answer-ack", new AnswerAck(session.getCurrentQuestionIndex()));
            broadcast(session, new GameEvent(ANSWER_COUNT, new AnswerCountData(
                    session.getCurrentQuestionIndex(), session.getCurrentAnswers().size(), session.playerCount())));

            if (allConnectedPlayersAnswered(session)) {
                reveal(session);
            }
        });
    }

    // =====================================================================
    // Host actions
    // =====================================================================

    public void startGame(String roomCode, Long userId) {
        registry.run(roomCode, session -> {
            requireHost(session, userId);
            session.touch();
            if (session.getState() != GameState.LOBBY) {
                throw new GameException("INVALID_STATE", "The game has already started");
            }
            if (session.playerCount() == 0) {
                throw new GameException("NO_PLAYERS", "Wait for at least one player to join");
            }
            startQuestion(session, 0);
        });
    }

    /** Host freezes the clock on the open question. Players cannot answer until it resumes. */
    public void pauseGame(String roomCode, Long userId) {
        registry.run(roomCode, session -> {
            requireHost(session, userId);
            session.touch();
            if (session.getState() != GameState.QUESTION) {
                throw new GameException("INVALID_STATE", "No question is open");
            }
            if (session.isPaused()) return; // idempotent: a double click does nothing
            long remaining = Math.max(0L, session.getQuestionEndsAtMs() - System.currentTimeMillis());
            cancelTimer(session.getRoomCode());
            session.pause(remaining);
            publish(session, new GameEvent(PAUSED, new PausedData(session.getCurrentQuestionIndex(), remaining)));
        });
    }

    /** Host restarts the clock with exactly the time that was left. */
    public void resumeGame(String roomCode, Long userId) {
        registry.run(roomCode, session -> {
            requireHost(session, userId);
            session.touch();
            if (session.getState() != GameState.QUESTION) {
                throw new GameException("INVALID_STATE", "No question is open");
            }
            if (!session.isPaused()) return;

            GameQuestion q = session.currentQuestion();
            long limitMs = q.timeLimitSeconds() * 1000L;
            long remaining = session.getPausedRemainingMs();
            long now = System.currentTimeMillis();
            // Shift the start so that "elapsed" keeps counting only the time the question was running.
            long startedAt = now - (limitMs - remaining);
            long endsAt = now + remaining;
            session.resumeQuestion(startedAt, endsAt);

            QuestionData old = session.getLastQuestion();
            QuestionData resumed = new QuestionData(old.questionIndex(), old.totalQuestions(), old.text(),
                    old.imageUrl(), old.options(), old.timeLimitSeconds(), old.points(),
                    startedAt, endsAt, now, old.type());
            session.setLastQuestion(resumed);
            publish(session, new GameEvent(QUESTION, resumed));

            final String code = session.getRoomCode();
            final int index = session.getCurrentQuestionIndex();
            armTimer(code, index, remaining + ANSWER_GRACE_MS);
        });
    }

    /** Host throws the open question away: nobody scores, and the game moves straight on. */
    public void skipQuestion(String roomCode, Long userId) {
        registry.run(roomCode, session -> {
            requireHost(session, userId);
            session.touch();
            if (session.getState() != GameState.QUESTION) {
                throw new GameException("INVALID_STATE", "No question is open");
            }
            cancelTimer(session.getRoomCode());
            session.clearPause();

            GameQuestion q = session.currentQuestion();
            session.getQuestionStats().add(new QuestionStats(session.getCurrentQuestionIndex(), q.text(),
                    q.type().name(), true, 0, 0, session.playerCount(), 0L, correctAnswerLabel(q)));

            int next = session.getCurrentQuestionIndex() + 1;
            if (next >= session.getQuestions().size()) {
                finish(session);
            } else {
                startQuestion(session, next);
            }
        });
    }

    /** Host ends the current question early. */
    public void revealNow(String roomCode, Long userId) {
        registry.run(roomCode, session -> {
            requireHost(session, userId);
            session.touch();
            if (session.getState() != GameState.QUESTION) {
                throw new GameException("INVALID_STATE", "No question is open");
            }
            reveal(session);
        });
    }

    /** Host moves on from the reveal screen: next question, or the final results. */
    public void nextQuestion(String roomCode, Long userId) {
        registry.run(roomCode, session -> {
            requireHost(session, userId);
            session.touch();
            if (session.getState() != GameState.REVEAL) {
                throw new GameException("INVALID_STATE", "Finish the current question first");
            }
            int next = session.getCurrentQuestionIndex() + 1;
            if (next >= session.getQuestions().size()) {
                finish(session);
            } else {
                startQuestion(session, next);
            }
        });
    }

    /** Host closes the room. Everyone is told, then the session is dropped. */
    public void endGame(String roomCode, Long userId) {
        registry.run(roomCode, session -> {
            requireHost(session, userId);
            cancelTimer(roomCode);
            broadcast(session, new GameEvent(CANCELLED, new CancelledData("The host ended the game")));
            registry.remove(roomCode);
        });
        log.info("Game {} ended by host", roomCode);
    }

    /** Host removes a player — lobby only. */
    public void kick(String roomCode, Long userId, String playerId) {
        registry.run(roomCode, session -> {
            requireHost(session, userId);
            session.touch();
            if (session.getState() != GameState.LOBBY) {
                throw new GameException("INVALID_STATE", "Players can only be removed in the lobby");
            }
            Player removed = session.removePlayer(playerId);
            if (removed == null) {
                throw new GameException("PLAYER_NOT_FOUND", "That player is not in the game");
            }
            registry.unbind(removed.getConnectionId());
            sendPrivate(removed.getConnectionId(), "/queue/kicked",
                    new ErrorEvent("KICKED", "The host removed you from the game"));
            broadcastLobby(session);
        });
    }

    // =====================================================================
    // Everyone: resync after a refresh / reconnect
    // =====================================================================

    public void sync(String roomCode, String connId, Long userId) {
        sync(roomCode, connId, userId, null);
    }

    /**
     * hostSessionId is the STOMP session id of the caller. Hosts all share their username as
     * principal name, so the session id is what tells one host browser tab from another.
     */
    public void sync(String roomCode, String connId, Long userId, String hostSessionId) {
        registry.run(roomCode, session -> {
            session.touch();
            boolean host = userId != null && userId.equals(session.getHostUserId());
            if (host && hostSessionId != null) {
                boolean wasAway = session.isHostAway();
                session.hostArrived(hostSessionId);
                registry.bind(hostSessionId, roomCode);
                if (wasAway) {
                    broadcast(session, new GameEvent(HOST_STATUS, new HostStatusData(true)));
                }
            }
            Player player = host ? null : session.findPlayerByConnection(connId);
            String role = host ? "HOST" : (player != null ? "PLAYER" : "SPECTATOR");

            Integer answeredOption = null;
            String answeredText = null;
            boolean questionOnScreen = session.getState() == GameState.QUESTION
                    || session.getState() == GameState.REVEAL;
            if (player != null && questionOnScreen) {
                PlayerAnswer answer = session.getCurrentAnswers().get(player.getId());
                if (answer != null) {
                    if (answer.optionIndex() >= 0) answeredOption = answer.optionIndex();
                    answeredText = answer.text();
                }
            }
            sendPrivate(connId, "/queue/sync", new SyncData(role,
                    player == null ? null : ack(session, player),
                    session.getLastEvent(),
                    player == null ? null : player.getLastResult(),
                    answeredOption,
                    answeredText,
                    questionOnScreen ? session.getLastQuestion() : null,
                    System.currentTimeMillis(),
                    !session.isHostAway()));
        });
    }

    // =====================================================================
    // Disconnects
    // =====================================================================

    @EventListener
    public void onDisconnect(SessionDisconnectEvent event) {
        Principal user = event.getUser();
        if (user != null) {
            handleDisconnect(user.getName());
        }
        if (event.getSessionId() != null) {
            handleDisconnect(event.getSessionId()); // a host's tab is tracked by session id
        }
    }

    void handleDisconnect(String connId) {
        String roomCode = registry.roomOf(connId);
        if (roomCode == null) return;

        registry.runIfPresent(roomCode, session -> {
            Player player = session.findPlayerByConnection(connId);
            registry.unbind(connId);
            if (player == null) {
                // Not a player: was it the host's current tab? (An older tab that a newer one
                // replaced no longer matches and is ignored.)
                if (connId.equals(session.getHostSessionId()) && session.getState() != GameState.FINISHED) {
                    session.hostLeft(System.currentTimeMillis());
                    broadcast(session, new GameEvent(HOST_STATUS, new HostStatusData(false)));
                }
                return;
            }

            if (session.getState() == GameState.LOBBY) {
                session.removePlayer(player.getId());
                broadcastLobby(session);
            } else {
                // Keep their score; they can come back with their reconnect token.
                player.setConnected(false);
                if (session.getState() == GameState.QUESTION && !session.isPaused()
                        && allConnectedPlayersAnswered(session)) {
                    reveal(session);
                }
            }
        });
    }

    // =====================================================================
    // Internals — all of these assume the caller is inside registry.run / call for that game
    // =====================================================================

    private void startQuestion(GameSession session, int index) {
        GameQuestion q = session.getQuestions().get(index);
        long now = System.currentTimeMillis();
        long limitMs = q.timeLimitSeconds() * 1000L;
        session.beginQuestion(index, now, now + limitMs);

        List<OptionData> options = new ArrayList<>();
        if (!q.isTyped()) { // a typed question's options ARE the answers: never send them
            for (GameOption o : q.options()) {
                options.add(new OptionData(o.index(), o.text())); // NOTE: no `correct` flag
            }
        }
        QuestionData questionData = new QuestionData(index, session.getQuestions().size(),
                q.text(), q.imageUrl(), options, q.timeLimitSeconds(), q.points(),
                now, now + limitMs, now, q.type().name());
        session.setLastQuestion(questionData);
        publish(session, new GameEvent(QUESTION, questionData));

        final String roomCode = session.getRoomCode();
        armTimer(roomCode, index, limitMs + ANSWER_GRACE_MS);
    }

    private void armTimer(String roomCode, int questionIndex, long delayMs) {
        cancelTimer(roomCode);
        timers.put(roomCode, scheduler.schedule(() -> expireIfDue(roomCode, questionIndex),
                delayMs, TimeUnit.MILLISECONDS));
    }

    private void cancelTimer(String roomCode) {
        ScheduledFuture<?> timer = timers.remove(roomCode);
        if (timer != null) {
            timer.cancel(false);
        }
    }

    /** Redis mode: closes questions whose own instance never did (it restarted or died). */
    private void recoverOverdueQuestions() {
        try {
            for (String roomCode : registry.overdueRooms(System.currentTimeMillis())) {
                expireIfDue(roomCode, null);
            }
        } catch (Exception e) {
            log.error("Recovering overdue questions failed", e);
        }
    }

    /**
     * Closes the open question if its time really is up. Timers are only hints: another instance
     * may have moved the game on, or the host may have paused / resumed it (which changes the
     * deadline) since this timer was armed, so everything is re-checked against the game itself.
     * expectedIndex null = any question.
     */
    private void expireIfDue(String roomCode, Integer expectedIndex) {
        try {
            registry.runIfPresent(roomCode, session -> {
                if (session.getState() == GameState.QUESTION && !session.isPaused()
                        && (expectedIndex == null || session.getCurrentQuestionIndex() == expectedIndex)
                        && System.currentTimeMillis() >= session.getQuestionEndsAtMs()) {
                    reveal(session);
                }
            });
        } catch (Exception e) {
            // A scheduled task that throws is silently swallowed — make sure we see it.
            log.error("Auto-reveal failed for room {}", roomCode, e);
        }
    }

    private void reveal(GameSession session) {
        cancelTimer(session.getRoomCode());
        session.clearPause();
        session.setState(GameState.REVEAL);

        GameQuestion q = session.currentQuestion();
        boolean typed = q.isTyped();
        int[] optionCounts = typed ? new int[0] : new int[q.options().size()];
        Map<String, Integer> gained = new HashMap<>();
        int answered = 0;
        int correctCount = 0;
        long elapsedTotal = 0L;

        for (Player p : session.getPlayers()) {
            PlayerAnswer a = session.getCurrentAnswers().get(p.getId());
            if (a == null) continue;
            answered++;
            elapsedTotal += a.elapsedMs();
            if (!typed) optionCounts[a.optionIndex()]++;
            if (a.correct()) {
                correctCount++;
                p.award(a.points());
                gained.put(p.getId(), a.points());
            }
        }

        List<LeaderboardEntry> full = GameLogic.buildLeaderboard(session.getPlayers(), gained);
        List<LeaderboardEntry> top = full.subList(0, Math.min(REVEAL_LEADERBOARD_SIZE, full.size()));
        List<TeamEntry> teams = session.isTeamMode()
                ? GameLogic.buildTeamLeaderboard(session.getPlayers(), session.getTeamCount(), gained)
                : List.of();
        boolean last = session.getCurrentQuestionIndex() == session.getQuestions().size() - 1;

        session.getQuestionStats().add(new QuestionStats(session.getCurrentQuestionIndex(), q.text(),
                q.type().name(), false, answered, correctCount, session.playerCount(),
                answered == 0 ? 0L : elapsedTotal / answered, correctAnswerLabel(q)));

        publish(session, new GameEvent(REVEAL, new RevealData(session.getCurrentQuestionIndex(),
                q.type().name(), typed ? -1 : q.correctIndex(), typed ? q.acceptedAnswers() : List.of(),
                optionCounts, answered, correctCount, List.copyOf(top), teams, last)));

        // Each player privately learns how THEY did.
        Map<String, Integer> rankById = new HashMap<>();
        for (LeaderboardEntry e : full) rankById.put(e.playerId(), e.rank());
        for (Player p : session.getPlayers()) {
            PlayerAnswer a = session.getCurrentAnswers().get(p.getId());
            AnswerResult result = new AnswerResult(session.getCurrentQuestionIndex(), a != null,
                    a != null && a.correct(), gained.getOrDefault(p.getId(), 0), p.getScore(),
                    rankById.getOrDefault(p.getId(), full.size()));
            p.setLastResult(result);
            if (p.isConnected()) {
                sendPrivate(p.getConnectionId(), "/queue/answer-result", result);
            }
        }
    }

    /** The answer shown in the post-game breakdown: the first accepted answer or the correct option. */
    private static String correctAnswerLabel(GameQuestion q) {
        List<String> accepted = q.acceptedAnswers();
        return accepted.isEmpty() ? "" : accepted.get(0);
    }

    private void finish(GameSession session) {
        cancelTimer(session.getRoomCode());
        session.clearPause();
        session.setState(GameState.FINISHED);
        List<LeaderboardEntry> board = GameLogic.buildLeaderboard(session.getPlayers(), Map.of());
        List<TeamEntry> teams = session.isTeamMode()
                ? GameLogic.buildTeamLeaderboard(session.getPlayers(), session.getTeamCount(), Map.of())
                : List.of();
        publish(session, new GameEvent(FINISHED, new FinishedData(session.getQuizTitle(),
                session.getQuestions().size(), board, teams, List.copyOf(session.getQuestionStats()))));
    }

    private boolean allConnectedPlayersAnswered(GameSession session) {
        List<Player> connected = session.connectedPlayers();
        if (connected.isEmpty()) return false;
        for (Player p : connected) {
            if (!session.getCurrentAnswers().containsKey(p.getId())) return false;
        }
        return true;
    }

    private void requireHost(GameSession session, Long userId) {
        if (userId == null || !userId.equals(session.getHostUserId())) {
            throw new GameException("NOT_HOST", "Only the host can do that");
        }
    }

    private LobbyData lobbyData(GameSession session) {
        List<PlayerInfo> players = new ArrayList<>();
        for (Player p : session.getPlayers()) {
            players.add(new PlayerInfo(p.getId(), p.getNickname(), p.isConnected(), p.getTeamIndex()));
        }
        return new LobbyData(session.getRoomCode(), session.getQuizTitle(), players, session.getTeamCount());
    }

    private void broadcastLobby(GameSession session) {
        publish(session, new GameEvent(LOBBY_UPDATE, lobbyData(session)));
    }

    private JoinAck ack(GameSession session, Player player) {
        return new JoinAck(session.getRoomCode(), player.getId(), player.getReconnectToken(),
                player.getNickname(), player.getTeamIndex());
    }

    /** Broadcast AND remember as the state a reconnecting client should see. */
    private void publish(GameSession session, GameEvent event) {
        session.setLastEvent(event);
        broadcast(session, event);
    }

    /** Broadcast only (transient events such as answer counts). */
    private void broadcast(GameSession session, GameEvent event) {
        String destination = "/topic/room/" + session.getRoomCode();
        if (bus != null) {
            bus.topic(destination, event);
        } else {
            messaging.convertAndSend(destination, event);
        }
    }

    private void sendPrivate(String connId, String destination, Object payload) {
        if (connId == null) {
            return;
        }
        if (bus != null) {
            bus.user(connId, destination, payload);
        } else {
            messaging.convertAndSendToUser(connId, destination, payload);
        }
    }

    private static String shortId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    void cleanupStaleGames() {
        try {
            long now = System.currentTimeMillis();
            for (String roomCode : registry.codes()) {
                registry.runIfPresent(roomCode, session -> {
                    long idle = now - session.getLastActivityMs();
                    boolean stale = idle > IDLE_TIMEOUT_MS
                            || (session.getState() == GameState.FINISHED && idle > FINISHED_TIMEOUT_MS);
                    boolean hostGone = session.isHostAway() && session.getState() != GameState.FINISHED
                            && now - session.getHostAwaySinceMs() > HOST_AWAY_TIMEOUT_MS;
                    if (hostGone) {
                        cancelTimer(roomCode);
                        broadcast(session, new GameEvent(CANCELLED,
                                new CancelledData("The host left the game and did not come back")));
                        registry.remove(roomCode);
                        log.info("Closed game {}: host away for over {} minutes", roomCode,
                                TimeUnit.MILLISECONDS.toMinutes(HOST_AWAY_TIMEOUT_MS));
                    } else if (stale) {
                        cancelTimer(roomCode);
                        registry.remove(roomCode);
                        log.info("Removed stale game {}", roomCode);
                    }
                });
            }
        } catch (Exception e) {
            log.error("Game cleanup failed", e);
        }
    }
}