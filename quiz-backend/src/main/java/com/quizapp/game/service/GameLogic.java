package com.quizapp.game.service;

import com.quizapp.game.GameDtos.LeaderboardEntry;
import com.quizapp.game.GameDtos.TeamEntry;
import com.quizapp.game.GameException;
import com.quizapp.game.model.Player;

import java.security.SecureRandom;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Pure, framework-free rules of the game: scoring, ranking, validation. */
public final class GameLogic {

    public static final int MAX_NICKNAME_LENGTH = 20;
    public static final int MAX_ANSWER_LENGTH = 100;
    public static final int MAX_TEAMS = 4;

    private GameLogic() {}

    /**
     * Kahoot-style speed scoring: answering instantly earns the full points,
     * answering at the very last moment earns half. Elapsed time is clamped to
     * [0, timeLimit] so a late-but-accepted answer never goes below 50%.
     */
    public static int calculatePoints(int basePoints, long elapsedMs, int timeLimitSeconds) {
        long limitMs = Math.max(1L, timeLimitSeconds * 1000L);
        double ratio = Math.min(1.0, Math.max(0.0, (double) elapsedMs / limitMs));
        return (int) Math.round(basePoints * (1.0 - ratio / 2.0));
    }

    /**
     * Sorts by score (desc), then correct answers (desc), then nickname.
     * Players with the same score share a rank (1, 2, 2, 4 ...).
     */
    public static List<LeaderboardEntry> buildLeaderboard(Collection<Player> players,
                                                          Map<String, Integer> gainedThisRound) {
        List<Player> sorted = new ArrayList<>(players);
        sorted.sort(Comparator
                .comparingInt(Player::getScore).reversed()
                .thenComparing(Comparator.comparingInt(Player::getCorrectCount).reversed())
                .thenComparing(p -> p.getNickname().toLowerCase()));

        List<LeaderboardEntry> entries = new ArrayList<>(sorted.size());
        int previousScore = Integer.MIN_VALUE;
        int previousRank = 0;
        for (int i = 0; i < sorted.size(); i++) {
            Player p = sorted.get(i);
            int rank = (p.getScore() == previousScore) ? previousRank : i + 1;
            int gained = gainedThisRound.getOrDefault(p.getId(), 0);
            entries.add(new LeaderboardEntry(rank, p.getId(), p.getNickname(),
                    p.getScore(), gained, p.getCorrectCount(), p.getTeamIndex()));
            previousScore = p.getScore();
            previousRank = rank;
        }
        return entries;
    }

    /** Trims, collapses whitespace, strips control characters, enforces 1..20 chars. */
    public static String normalizeNickname(String raw) {
        if (raw == null) {
            throw new GameException("INVALID_NICKNAME", "Please enter a nickname");
        }
        String cleaned = raw.replaceAll("\\p{Cntrl}", "").replaceAll("\\s+", " ").trim();
        if (cleaned.isEmpty()) {
            throw new GameException("INVALID_NICKNAME", "Please enter a nickname");
        }
        if (cleaned.length() > MAX_NICKNAME_LENGTH) {
            throw new GameException("INVALID_NICKNAME",
                    "Nickname can be at most " + MAX_NICKNAME_LENGTH + " characters");
        }
        return cleaned;
    }

    // ---------- type-the-answer ----------

    /** What a player typed, tidied up; rejects empty and over-long answers. */
    public static String cleanAnswerText(String raw) {
        String cleaned = raw == null ? "" : raw.replaceAll("\\p{Cntrl}", "").replaceAll("\\s+", " ").trim();
        if (cleaned.isEmpty()) {
            throw new GameException("INVALID_ANSWER", "Type an answer first");
        }
        if (cleaned.length() > MAX_ANSWER_LENGTH) {
            throw new GameException("INVALID_ANSWER", "Answers can be at most " + MAX_ANSWER_LENGTH + " characters");
        }
        return cleaned;
    }

    /**
     * Forgiving form used only for comparing answers: ignores case, accents, extra spaces
     * and punctuation at the ends ("  Café! " equals "cafe").
     */
    public static String normalizeAnswer(String raw) {
        if (raw == null) return "";
        String s = Normalizer.normalize(raw, Normalizer.Form.NFKD)
                .replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", " ");
        return s.replaceAll("^[\\p{P}\\s]+|[\\p{P}\\s]+$", "");
    }

    public static boolean matchesAnyAnswer(String given, List<String> accepted) {
        String wanted = normalizeAnswer(given);
        if (wanted.isEmpty()) return false;
        for (String candidate : accepted) {
            if (wanted.equals(normalizeAnswer(candidate))) return true;
        }
        return false;
    }

    // ---------- teams ----------

    /** 0/1 (or null) mean no teams; anything above MAX_TEAMS is capped. */
    public static int clampTeamCount(Integer requested) {
        if (requested == null || requested < 2) return 0;
        return Math.min(requested, MAX_TEAMS);
    }

    /** New players go to the smallest team (lowest number on a tie), so teams stay balanced. */
    public static int pickTeam(int[] memberCounts) {
        int best = 0;
        for (int i = 1; i < memberCounts.length; i++) {
            if (memberCounts[i] < memberCounts[best]) best = i;
        }
        return best;
    }

    /**
     * Teams ranked by the AVERAGE score of their players (so a team with one more
     * member has no edge). Equal scores share a rank. Empty teams are listed with 0.
     */
    public static List<TeamEntry> buildTeamLeaderboard(Collection<Player> players, int teamCount,
                                                       Map<String, Integer> gainedThisRound) {
        int[] members = new int[teamCount];
        long[] scoreTotals = new long[teamCount];
        long[] gainedTotals = new long[teamCount];
        for (Player p : players) {
            Integer team = p.getTeamIndex();
            if (team == null || team < 0 || team >= teamCount) continue;
            members[team]++;
            scoreTotals[team] += p.getScore();
            gainedTotals[team] += gainedThisRound.getOrDefault(p.getId(), 0);
        }

        List<TeamEntry> unranked = new ArrayList<>(teamCount);
        for (int t = 0; t < teamCount; t++) {
            int score = members[t] == 0 ? 0 : (int) Math.round((double) scoreTotals[t] / members[t]);
            int gained = members[t] == 0 ? 0 : (int) Math.round((double) gainedTotals[t] / members[t]);
            unranked.add(new TeamEntry(0, t, score, gained, members[t]));
        }
        unranked.sort(Comparator.comparingInt(TeamEntry::score).reversed()
                .thenComparingInt(TeamEntry::teamIndex));

        List<TeamEntry> ranked = new ArrayList<>(teamCount);
        int previousScore = Integer.MIN_VALUE;
        int previousRank = 0;
        for (int i = 0; i < unranked.size(); i++) {
            TeamEntry e = unranked.get(i);
            int rank = (e.score() == previousScore) ? previousRank : i + 1;
            ranked.add(new TeamEntry(rank, e.teamIndex(), e.score(), e.gained(), e.memberCount()));
            previousScore = e.score();
            previousRank = rank;
        }
        return ranked;
    }

    /** Six digits, easy to type on a phone. Uniqueness is enforced by the registry. */
    public static String generateRoomCode(SecureRandom random) {
        return String.format("%06d", random.nextInt(1_000_000));
    }
}