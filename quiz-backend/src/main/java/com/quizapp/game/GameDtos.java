package com.quizapp.game;

import java.io.Serializable;
import java.util.List;

/**
 * Every message that crosses the wire for live games. Kept in one file so the
 * whole protocol is readable at a glance (see GAME_PROTOCOL.md).
 *
 * IMPORTANT: nothing broadcast to players may reveal which option is correct
 * before the reveal phase — QuestionData therefore only carries index + text,
 * and for type-the-answer questions it carries no options at all.
 */
public final class GameDtos {

    private GameDtos() {}

    // ---------- inbound (client -> server) ----------
    /** teamCount: omitted / 0 / 1 = everyone plays solo; 2-4 = team mode. */
    public record CreateGameRequest(Long quizId, Integer teamCount) implements Serializable {}
    public record JoinRequest(String nickname, String reconnectToken) implements Serializable {}
    /**
     * Multiple choice / true-false send `optionIndex`; type-the-answer sends `text`.
     * (A static factory instead of a second constructor keeps JSON binding unambiguous.)
     */
    public record AnswerRequest(int questionIndex, Integer optionIndex, String text) implements Serializable {
        public static AnswerRequest choice(int questionIndex, int optionIndex) {
            return new AnswerRequest(questionIndex, optionIndex, null);
        }

        public static AnswerRequest typed(int questionIndex, String text) {
            return new AnswerRequest(questionIndex, null, text);
        }
    }
    public record KickRequest(String playerId) implements Serializable {}

    // ---------- REST responses ----------
    public record CreateGameResponse(String roomCode, String quizTitle, int questionCount, int teamCount) implements Serializable {}
    public record GameStatusResponse(String roomCode, String state, String quizTitle, int playerCount) implements Serializable {}

    // ---------- broadcast envelope: /topic/room/{code} ----------
    public record GameEvent(String type, Object data) implements Serializable {}

    /** teamIndex is null when the game is not in team mode. */
    public record PlayerInfo(String id, String nickname, boolean connected, Integer teamIndex) implements Serializable {}
    public record LobbyData(String roomCode, String quizTitle, List<PlayerInfo> players, int teamCount) implements Serializable {}

    public record OptionData(int index, String text) implements Serializable {}
    /** type: MULTIPLE_CHOICE | TRUE_FALSE | TYPE_ANSWER (options is empty for TYPE_ANSWER). */
    public record QuestionData(int questionIndex, int totalQuestions, String text, String imageUrl,
                               List<OptionData> options, int timeLimitSeconds, int points,
                               long startedAtMs, long endsAtMs, long serverNowMs, String type) implements Serializable {}

    public record AnswerCountData(int questionIndex, int answered, int totalPlayers) implements Serializable {}
    /** The host paused the open question; the clock is frozen with this much time left. */
    public record PausedData(int questionIndex, long remainingMs) implements Serializable {}
    /** Sent when the host's connection drops or comes back. */
    public record HostStatusData(boolean connected) implements Serializable {}

    public record LeaderboardEntry(int rank, String playerId, String nickname,
                                   int score, int gained, int correctCount, Integer teamIndex) implements Serializable {}
    /** Team score = average score of its players, so uneven teams stay fair. */
    public record TeamEntry(int rank, int teamIndex, int score, int gained, int memberCount) implements Serializable {}

    /**
     * correctOptionIndex is -1 for TYPE_ANSWER; correctAnswers lists the accepted answers
     * for TYPE_ANSWER (empty otherwise). optionCounts is empty for TYPE_ANSWER.
     */
    public record RevealData(int questionIndex, String type, int correctOptionIndex,
                             List<String> correctAnswers, int[] optionCounts,
                             int answeredCount, int correctCount,
                             List<LeaderboardEntry> leaderboard, List<TeamEntry> teams, boolean last) implements Serializable {}

    /** One row of the post-game breakdown. Aggregates only: no player is named. */
    public record QuestionStats(int questionIndex, String text, String type, boolean skipped,
                                int answered, int correct, int totalPlayers,
                                long avgResponseMs, String correctAnswer) implements Serializable {}
    public record FinishedData(String quizTitle, int totalQuestions, List<LeaderboardEntry> leaderboard,
                               List<TeamEntry> teams, List<QuestionStats> questionStats) implements Serializable {}
    public record CancelledData(String reason) implements Serializable {}

    // ---------- private (server -> one client): /user/queue/... ----------
    public record JoinAck(String roomCode, String playerId, String reconnectToken, String nickname,
                          Integer teamIndex) implements Serializable {}
    public record AnswerAck(int questionIndex) implements Serializable {}
    public record AnswerResult(int questionIndex, boolean answered, boolean correct,
                               int pointsAwarded, int totalScore, int rank) implements Serializable {}
    public record SyncData(String role, JoinAck me, GameEvent event, AnswerResult lastResult,
                           Integer answeredOption, String answeredText, QuestionData question,
                           long serverNowMs, boolean hostConnected) implements Serializable {}
    public record ErrorEvent(String code, String message) implements Serializable {}
}