package com.quizapp.game.model;

import com.quizapp.game.GameDtos.GameEvent;
import com.quizapp.game.GameDtos.QuestionData;
import com.quizapp.game.GameDtos.QuestionStats;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * All state of one live game. NOT thread-safe by itself: GameRegistry.run/call always
 * wraps any read-modify-write in a lock (a JVM monitor, or a Redis lock when the game
 * state lives in Redis).
 *
 * Serializable so the whole game can be snapshotted into Redis. The question timer is
 * deliberately NOT part of the session: it is a local ScheduledFuture owned by GameService.
 * Bump serialVersionUID whenever a field is added or removed, otherwise games saved by an
 * older version simply fail to load (they are dropped, never half-restored).
 */
public class GameSession implements Serializable {

    private static final long serialVersionUID = 2L;

    private final String roomCode;
    private final Long hostUserId;
    private final Long quizId;
    private final String quizTitle;
    private final List<GameQuestion> questions;
    /** 0 = everyone plays solo; 2-4 = team mode. */
    private final int teamCount;

    private final Map<String, Player> players = new LinkedHashMap<>();
    private final Map<String, PlayerAnswer> currentAnswers = new HashMap<>();
    /** One entry per finished (or skipped) question, for the post-game breakdown. */
    private final List<QuestionStats> questionStats = new ArrayList<>();

    private GameState state = GameState.LOBBY;
    private int currentQuestionIndex = -1;
    private long questionStartedAtMs;
    private long questionEndsAtMs;
    private boolean paused;
    private long pausedRemainingMs;
    private GameEvent lastEvent;
    private QuestionData lastQuestion;
    private volatile long lastActivityMs = System.currentTimeMillis();
    /** STOMP session of the host's browser tab, so we notice when THAT tab goes away. */
    private String hostSessionId;
    /** When the host's connection dropped; 0 = the host is here (or has not connected yet). */
    private long hostAwaySinceMs;
    /** Set when the game was removed during an operation, so it is not written back to Redis. */
    private transient boolean discarded;

    public GameSession(String roomCode, Long hostUserId, Long quizId, String quizTitle,
                       List<GameQuestion> questions) {
        this(roomCode, hostUserId, quizId, quizTitle, questions, 0);
    }

    public GameSession(String roomCode, Long hostUserId, Long quizId, String quizTitle,
                       List<GameQuestion> questions, int teamCount) {
        this.teamCount = teamCount;
        this.roomCode = roomCode;
        this.hostUserId = hostUserId;
        this.quizId = quizId;
        this.quizTitle = quizTitle;
        this.questions = List.copyOf(questions);
    }

    // ----- identity -----
    public String getRoomCode() { return roomCode; }
    public Long getHostUserId() { return hostUserId; }
    public Long getQuizId() { return quizId; }
    public String getQuizTitle() { return quizTitle; }
    public List<GameQuestion> getQuestions() { return questions; }
    public int getTeamCount() { return teamCount; }
    public boolean isTeamMode() { return teamCount >= 2; }

    // ----- state machine -----
    public GameState getState() { return state; }
    public void setState(GameState state) { this.state = state; }
    public int getCurrentQuestionIndex() { return currentQuestionIndex; }
    public long getQuestionStartedAtMs() { return questionStartedAtMs; }
    public long getQuestionEndsAtMs() { return questionEndsAtMs; }
    public GameEvent getLastEvent() { return lastEvent; }
    public void setLastEvent(GameEvent lastEvent) { this.lastEvent = lastEvent; }
    /** The QUESTION payload currently on screen (kept so a refresh during REVEAL can redraw it). */
    public QuestionData getLastQuestion() { return lastQuestion; }
    public void setLastQuestion(QuestionData lastQuestion) { this.lastQuestion = lastQuestion; }

    public GameQuestion currentQuestion() {
        return questions.get(currentQuestionIndex);
    }

    public void beginQuestion(int index, long startedAtMs, long endsAtMs) {
        this.state = GameState.QUESTION;
        this.currentQuestionIndex = index;
        this.questionStartedAtMs = startedAtMs;
        this.questionEndsAtMs = endsAtMs;
        this.currentAnswers.clear();
        this.paused = false;
        this.pausedRemainingMs = 0;
    }

    // ----- pause (host froze the clock on the open question) -----
    public boolean isPaused() { return paused; }
    public long getPausedRemainingMs() { return pausedRemainingMs; }

    public void pause(long remainingMs) {
        this.paused = true;
        this.pausedRemainingMs = remainingMs;
    }

    public void clearPause() {
        this.paused = false;
        this.pausedRemainingMs = 0;
    }

    /** Continue the open question with a fresh clock that excludes the time spent paused. */
    public void resumeQuestion(long startedAtMs, long endsAtMs) {
        this.questionStartedAtMs = startedAtMs;
        this.questionEndsAtMs = endsAtMs;
        clearPause();
    }

    public List<QuestionStats> getQuestionStats() { return questionStats; }

    // ----- discarded (removed while an operation was running) -----
    public boolean isDiscarded() { return discarded; }
    public void discard() { this.discarded = true; }

    // ----- host presence -----
    public String getHostSessionId() { return hostSessionId; }
    public boolean isHostAway() { return hostAwaySinceMs > 0; }
    public long getHostAwaySinceMs() { return hostAwaySinceMs; }
    public void hostArrived(String sessionId) { this.hostSessionId = sessionId; this.hostAwaySinceMs = 0; }
    public void hostLeft(long nowMs) { this.hostSessionId = null; this.hostAwaySinceMs = nowMs; }

    // ----- activity (for idle cleanup) -----
    public void touch() { lastActivityMs = System.currentTimeMillis(); }
    public long getLastActivityMs() { return lastActivityMs; }

    // ----- players -----
    public Collection<Player> getPlayers() { return Collections.unmodifiableCollection(players.values()); }
    public int playerCount() { return players.size(); }
    public void addPlayer(Player player) { players.put(player.getId(), player); }
    public Player removePlayer(String playerId) { return players.remove(playerId); }
    public Player getPlayer(String playerId) { return players.get(playerId); }

    public Player findPlayerByConnection(String connectionId) {
        if (connectionId == null) return null;
        for (Player p : players.values()) {
            if (connectionId.equals(p.getConnectionId())) return p;
        }
        return null;
    }

    public Player findPlayerByToken(String token) {
        if (token == null) return null;
        for (Player p : players.values()) {
            if (token.equals(p.getReconnectToken())) return p;
        }
        return null;
    }

    public boolean nicknameTaken(String nickname) {
        for (Player p : players.values()) {
            if (p.getNickname().equalsIgnoreCase(nickname)) return true;
        }
        return false;
    }

    /** How many players are on each team (index = team number). */
    public int[] teamMemberCounts() {
        int[] counts = new int[Math.max(teamCount, 0)];
        for (Player p : players.values()) {
            Integer team = p.getTeamIndex();
            if (team != null && team >= 0 && team < counts.length) counts[team]++;
        }
        return counts;
    }

    public int connectedPlayerCount() {
        int n = 0;
        for (Player p : players.values()) {
            if (p.isConnected()) n++;
        }
        return n;
    }

    public List<Player> connectedPlayers() {
        List<Player> list = new ArrayList<>();
        for (Player p : players.values()) {
            if (p.isConnected()) list.add(p);
        }
        return list;
    }

    // ----- answers for the current question -----
    public Map<String, PlayerAnswer> getCurrentAnswers() { return currentAnswers; }
}