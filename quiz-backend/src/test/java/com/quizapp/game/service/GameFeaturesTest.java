package com.quizapp.game.service;

import com.quizapp.dto.response.OptionResponse;
import com.quizapp.dto.response.QuestionResponse;
import com.quizapp.dto.response.QuizResponse;
import com.quizapp.entity.QuestionType;
import com.quizapp.entity.User;
import com.quizapp.game.GameDtos.AnswerRequest;
import com.quizapp.game.GameDtos.AnswerResult;
import com.quizapp.game.GameDtos.CreateGameResponse;
import com.quizapp.game.GameDtos.FinishedData;
import com.quizapp.game.GameDtos.JoinAck;
import com.quizapp.game.GameDtos.JoinRequest;
import com.quizapp.game.GameDtos.LobbyData;
import com.quizapp.game.GameDtos.PausedData;
import com.quizapp.game.GameDtos.QuestionData;
import com.quizapp.game.GameDtos.QuestionStats;
import com.quizapp.game.GameDtos.RevealData;
import com.quizapp.game.GameDtos.SyncData;
import com.quizapp.game.GameDtos.TeamEntry;
import com.quizapp.game.GameException;
import com.quizapp.game.model.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Milestone 5: question types, pause/skip, analytics and teams, played against the real GameService. */
class GameFeaturesTest {

    private GameServiceTest.RecordingTemplate template;
    private GameRegistry registry;
    private GameService service;
    private final User host = User.builder().id(1L).build();
    private static final long HOST_ID = 1L;

    @BeforeEach
    void setUp() {
        template = new GameServiceTest.RecordingTemplate();
        registry = new GameRegistry();
        service = new GameService(registry, template);
    }

    @AfterEach
    void tearDown() {
        service.shutdown();
    }

    // ---------- helpers ----------

    private static QuestionResponse choice(long id, String text, int limitSeconds, int correctIndex) {
        List<OptionResponse> options = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            options.add(OptionResponse.builder().optionText("option " + i).isCorrect(i == correctIndex).build());
        }
        return QuestionResponse.builder().id(id).questionText(text).timeLimitSeconds(limitSeconds)
                .points(1000).type(QuestionType.MULTIPLE_CHOICE).options(options).build();
    }

    private static QuestionResponse trueFalse(long id, String text, boolean answerIsTrue) {
        return QuestionResponse.builder().id(id).questionText(text).timeLimitSeconds(20).points(1000)
                .type(QuestionType.TRUE_FALSE)
                .options(List.of(
                        OptionResponse.builder().optionText("True").isCorrect(answerIsTrue).build(),
                        OptionResponse.builder().optionText("False").isCorrect(!answerIsTrue).build()))
                .build();
    }

    private static QuestionResponse typed(long id, String text, String... accepted) {
        List<OptionResponse> options = new ArrayList<>();
        for (String a : accepted) {
            options.add(OptionResponse.builder().optionText(a).isCorrect(true).build());
        }
        return QuestionResponse.builder().id(id).questionText(text).timeLimitSeconds(20).points(1000)
                .type(QuestionType.TYPE_ANSWER).options(options).build();
    }

    private String openGame(Integer teams, QuestionResponse... questions) {
        QuizResponse quiz = QuizResponse.builder().id(7L).title("Test Quiz").questions(List.of(questions)).build();
        return service.createGame(quiz, host, teams).roomCode();
    }

    private JoinAck join(String room, String connection, String nickname) {
        service.join(room, connection, new JoinRequest(nickname, null));
        return template.lastPrivate(connection, "/queue/join", JoinAck.class);
    }

    private static String errorCode(Runnable action) {
        try {
            action.run();
            return null;
        } catch (GameException e) {
            return e.getCode();
        }
    }

    private RevealData reveal() {
        return (RevealData) template.lastBroadcast("REVEAL").data();
    }

    // ---------- type-the-answer ----------

    @Test
    void typedQuestionNeverSendsItsAnswersToPlayers() {
        String room = openGame(null, typed(1, "Capital of France?", "Paris"));
        join(room, "c1", "Ann");
        service.startGame(room, HOST_ID);

        QuestionData asked = (QuestionData) template.lastBroadcast("QUESTION").data();
        assertEquals("TYPE_ANSWER", asked.type());
        assertTrue(asked.options().isEmpty());
    }

    @Test
    void typedAnswersIgnoreCaseAccentsAndPunctuation() {
        String room = openGame(null, typed(1, "Capital of France?", "Paris", "Paname"));
        join(room, "c1", "Ann");
        join(room, "c2", "Bo");
        join(room, "c3", "Cy");
        join(room, "c4", "Di");
        service.startGame(room, HOST_ID);

        service.submitAnswer(room, "c1", AnswerRequest.typed(0, "  paris! "));
        service.submitAnswer(room, "c2", AnswerRequest.typed(0, "PANAME"));
        service.submitAnswer(room, "c3", AnswerRequest.typed(0, "London"));
        service.submitAnswer(room, "c4", AnswerRequest.typed(0, "Pàris"));

        assertEquals("REVEAL", service.status(room).state());
        RevealData reveal = reveal();
        assertEquals("TYPE_ANSWER", reveal.type());
        assertEquals(-1, reveal.correctOptionIndex());
        assertEquals(List.of("Paris", "Paname"), reveal.correctAnswers());
        assertEquals(4, reveal.answeredCount());
        assertEquals(3, reveal.correctCount());
        assertEquals(0, reveal.optionCounts().length);
        assertTrue(template.lastPrivate("c1", "/queue/answer-result", AnswerResult.class).correct());
        assertFalse(template.lastPrivate("c3", "/queue/answer-result", AnswerResult.class).correct());
    }

    @Test
    void typedAnswersAreValidated() {
        String room = openGame(null, typed(1, "Q", "Paris"));
        join(room, "c1", "Ann");
        join(room, "c2", "Bo");
        service.startGame(room, HOST_ID);

        assertEquals("INVALID_ANSWER", errorCode(() -> service.submitAnswer(room, "c1", AnswerRequest.typed(0, "   "))));
        assertEquals("INVALID_ANSWER", errorCode(() -> service.submitAnswer(room, "c1", AnswerRequest.typed(0, null))));
        assertEquals("INVALID_ANSWER", errorCode(() ->
                service.submitAnswer(room, "c1", AnswerRequest.typed(0, "x".repeat(101)))));
        // a rejected answer does not use up the player's one answer
        service.submitAnswer(room, "c1", AnswerRequest.typed(0, "Paris"));
        assertEquals("ALREADY_ANSWERED", errorCode(() -> service.submitAnswer(room, "c1", AnswerRequest.typed(0, "Paris"))));
    }

    @Test
    void aChoiceQuestionNeedsAnOptionIndex() {
        String room = openGame(null, choice(1, "Q", 20, 0));
        join(room, "c1", "Ann");
        join(room, "c2", "Bo");
        service.startGame(room, HOST_ID);
        assertEquals("INVALID_OPTION", errorCode(() -> service.submitAnswer(room, "c1", AnswerRequest.typed(0, "option 0"))));
    }

    @Test
    void syncReturnsWhatAPlayerTyped() {
        String room = openGame(null, typed(1, "Q", "Paris"));
        join(room, "c1", "Ann");
        join(room, "c2", "Bo");
        service.startGame(room, HOST_ID);
        service.submitAnswer(room, "c1", AnswerRequest.typed(0, "Lyon"));

        service.sync(room, "c1", null);
        SyncData sync = template.lastPrivate("c1", "/queue/sync", SyncData.class);
        assertEquals("Lyon", sync.answeredText());
        assertNull(sync.answeredOption());
    }

    @Test
    void aTypedQuestionNeedsAtLeastOneAcceptedAnswer() {
        QuestionResponse empty = QuestionResponse.builder().id(1L).questionText("Q").timeLimitSeconds(20).points(1000)
                .type(QuestionType.TYPE_ANSWER).options(List.of()).build();
        assertEquals("INVALID_QUIZ", errorCode(() -> openGame(null, empty)));
    }

    // ---------- true / false ----------

    @Test
    void trueFalseIsAChoiceQuestionWithTwoOptions() {
        String room = openGame(null, trueFalse(1, "The sky is blue", true));
        join(room, "c1", "Ann");
        join(room, "c2", "Bo");
        service.startGame(room, HOST_ID);

        QuestionData asked = (QuestionData) template.lastBroadcast("QUESTION").data();
        assertEquals("TRUE_FALSE", asked.type());
        assertEquals(2, asked.options().size());

        service.submitAnswer(room, "c1", AnswerRequest.choice(0, 0));
        service.submitAnswer(room, "c2", AnswerRequest.choice(0, 1));
        assertEquals(0, reveal().correctOptionIndex());
        assertTrue(template.lastPrivate("c1", "/queue/answer-result", AnswerResult.class).correct());
        assertFalse(template.lastPrivate("c2", "/queue/answer-result", AnswerResult.class).correct());
    }

    @Test
    void trueFalseWithThreeOptionsCannotBeHosted() {
        QuestionResponse bad = QuestionResponse.builder().id(1L).questionText("Q").timeLimitSeconds(20).points(1000)
                .type(QuestionType.TRUE_FALSE)
                .options(List.of(
                        OptionResponse.builder().optionText("True").isCorrect(true).build(),
                        OptionResponse.builder().optionText("False").isCorrect(false).build(),
                        OptionResponse.builder().optionText("Maybe").isCorrect(false).build()))
                .build();
        assertEquals("INVALID_QUIZ", errorCode(() -> openGame(null, bad)));
    }

    // ---------- pause / resume ----------

    @Test
    void pausingFreezesTheClockAndBlocksAnswers() throws InterruptedException {
        String room = openGame(null, choice(1, "Fast", 1, 0));
        join(room, "c1", "Ann");
        join(room, "c2", "Bo");
        service.startGame(room, HOST_ID);

        service.pauseGame(room, HOST_ID);
        PausedData paused = (PausedData) template.lastBroadcast("PAUSED").data();
        assertEquals(0, paused.questionIndex());
        assertTrue(paused.remainingMs() > 0 && paused.remainingMs() <= 1000);

        assertEquals("PAUSED", errorCode(() -> service.submitAnswer(room, "c1", AnswerRequest.choice(0, 0))));

        Thread.sleep(2000); // longer than the 1s limit + grace: a running timer would have revealed by now
        assertEquals("QUESTION", service.status(room).state());
    }

    @Test
    void resumingGivesBackTheTimeThatWasLeftAndReschedulesTheTimer() throws InterruptedException {
        String room = openGame(null, choice(1, "Fast", 2, 0));
        join(room, "c1", "Ann");
        join(room, "c2", "Bo");
        service.startGame(room, HOST_ID);
        long originalEnd = ((QuestionData) template.lastBroadcast("QUESTION").data()).endsAtMs();

        service.pauseGame(room, HOST_ID);
        Thread.sleep(1500);
        service.resumeGame(room, HOST_ID);

        QuestionData resumed = (QuestionData) template.lastBroadcast("QUESTION").data();
        assertTrue(resumed.endsAtMs() > originalEnd + 1000); // the 1.5s pause was not charged to the players
        assertEquals(2, resumed.timeLimitSeconds());

        // answers work again, and the question still ends on its own afterwards
        service.submitAnswer(room, "c1", AnswerRequest.choice(0, 0));
        assertEquals("QUESTION", service.status(room).state());
        Thread.sleep(2800);
        assertEquals("REVEAL", service.status(room).state());
    }

    @Test
    void pauseAndResumeAreHostOnlyAndIdempotent() {
        String room = openGame(null, choice(1, "Q", 20, 0));
        join(room, "c1", "Ann");
        assertEquals("INVALID_STATE", errorCode(() -> service.pauseGame(room, HOST_ID))); // still in the lobby
        service.startGame(room, HOST_ID);

        assertEquals("NOT_HOST", errorCode(() -> service.pauseGame(room, null)));
        assertEquals("NOT_HOST", errorCode(() -> service.resumeGame(room, 99L)));
        service.pauseGame(room, HOST_ID);
        service.pauseGame(room, HOST_ID); // double click: nothing happens
        service.resumeGame(room, HOST_ID);
        service.resumeGame(room, HOST_ID);
        assertEquals("QUESTION", service.status(room).state());
    }

    @Test
    void revealNowWorksWhilePausedAndClearsThePause() {
        String room = openGame(null, choice(1, "Q", 20, 0), choice(2, "Q2", 20, 1));
        join(room, "c1", "Ann");
        service.startGame(room, HOST_ID);
        service.pauseGame(room, HOST_ID);
        service.revealNow(room, HOST_ID);
        assertEquals("REVEAL", service.status(room).state());

        service.nextQuestion(room, HOST_ID);
        // the next question starts unpaused
        service.submitAnswer(room, "c1", AnswerRequest.choice(1, 1));
        assertEquals("REVEAL", service.status(room).state());
    }

    // ---------- skip ----------

    @Test
    void skippingMovesOnWithoutPointsAndIsRecorded() {
        String room = openGame(null, choice(1, "Q1", 20, 0), choice(2, "Q2", 20, 1));
        join(room, "c1", "Ann");
        join(room, "c2", "Bo");
        service.startGame(room, HOST_ID);
        service.submitAnswer(room, "c1", AnswerRequest.choice(0, 0)); // would have scored

        service.skipQuestion(room, HOST_ID);
        QuestionData next = (QuestionData) template.lastBroadcast("QUESTION").data();
        assertEquals(1, next.questionIndex());

        // finish the game and check nobody got points for the skipped question
        service.submitAnswer(room, "c1", AnswerRequest.choice(1, 1));
        service.submitAnswer(room, "c2", AnswerRequest.choice(1, 3));
        service.nextQuestion(room, HOST_ID);
        FinishedData finished = (FinishedData) template.lastBroadcast("FINISHED").data();

        assertEquals(2, finished.questionStats().size());
        QuestionStats skipped = finished.questionStats().get(0);
        assertTrue(skipped.skipped());
        assertEquals(0, skipped.answered());
        assertFalse(finished.questionStats().get(1).skipped());
        assertEquals(1, finished.leaderboard().get(0).correctCount()); // only the played question counted
    }

    @Test
    void skippingTheLastQuestionEndsTheGame() {
        String room = openGame(null, choice(1, "Only", 20, 0));
        join(room, "c1", "Ann");
        service.startGame(room, HOST_ID);
        assertEquals("NOT_HOST", errorCode(() -> service.skipQuestion(room, null)));
        service.skipQuestion(room, HOST_ID);
        assertEquals("FINISHED", service.status(room).state());
        assertEquals("INVALID_STATE", errorCode(() -> service.skipQuestion(room, HOST_ID)));
    }

    @Test
    void aPausedQuestionCanBeSkipped() {
        String room = openGame(null, choice(1, "Q1", 20, 0), choice(2, "Q2", 20, 1));
        join(room, "c1", "Ann");
        service.startGame(room, HOST_ID);
        service.pauseGame(room, HOST_ID);
        service.skipQuestion(room, HOST_ID);
        assertEquals("QUESTION", service.status(room).state());
        service.submitAnswer(room, "c1", AnswerRequest.choice(1, 1)); // not paused any more
        assertEquals("REVEAL", service.status(room).state());
    }

    // ---------- analytics ----------

    @Test
    void finishedDataCarriesPerQuestionStats() {
        String room = openGame(null, choice(1, "Easy", 20, 0), typed(2, "Hard", "Paris"));
        join(room, "c1", "Ann");
        join(room, "c2", "Bo");
        join(room, "c3", "Cy");
        service.startGame(room, HOST_ID);
        service.submitAnswer(room, "c1", AnswerRequest.choice(0, 0));
        service.submitAnswer(room, "c2", AnswerRequest.choice(0, 0));
        service.submitAnswer(room, "c3", AnswerRequest.choice(0, 2));
        service.nextQuestion(room, HOST_ID);
        service.submitAnswer(room, "c1", AnswerRequest.typed(1, "paris"));
        service.revealNow(room, HOST_ID); // Bo and Cy never answered
        service.nextQuestion(room, HOST_ID);

        FinishedData finished = (FinishedData) template.lastBroadcast("FINISHED").data();
        List<QuestionStats> stats = finished.questionStats();
        assertEquals(2, stats.size());

        assertEquals("Easy", stats.get(0).text());
        assertEquals(3, stats.get(0).answered());
        assertEquals(2, stats.get(0).correct());
        assertEquals(3, stats.get(0).totalPlayers());
        assertEquals("option 0", stats.get(0).correctAnswer());

        assertEquals("TYPE_ANSWER", stats.get(1).type());
        assertEquals(1, stats.get(1).answered());
        assertEquals(1, stats.get(1).correct());
        assertEquals("Paris", stats.get(1).correctAnswer());
    }

    // ---------- teams ----------

    @Test
    void soloGamesHaveNoTeams() {
        CreateGameResponse created = service.createGame(
                QuizResponse.builder().id(7L).title("T").questions(List.of(choice(1, "Q", 20, 0))).build(), host);
        assertEquals(0, created.teamCount());
        JoinAck ann = join(created.roomCode(), "c1", "Ann");
        assertNull(ann.teamIndex());
    }

    @Test
    void teamCountIsClamped() {
        assertEquals(0, GameLogic.clampTeamCount(null));
        assertEquals(0, GameLogic.clampTeamCount(1));
        assertEquals(2, GameLogic.clampTeamCount(2));
        assertEquals(4, GameLogic.clampTeamCount(9));
    }

    @Test
    void playersAreSpreadAcrossTeamsAndTheLobbyShowsIt() {
        String room = openGame(3, choice(1, "Q", 20, 0));
        JoinAck a = join(room, "c1", "Ann");
        JoinAck b = join(room, "c2", "Bo");
        JoinAck c = join(room, "c3", "Cy");
        JoinAck d = join(room, "c4", "Di");

        assertEquals(Integer.valueOf(0), a.teamIndex());
        assertEquals(Integer.valueOf(1), b.teamIndex());
        assertEquals(Integer.valueOf(2), c.teamIndex());
        assertEquals(Integer.valueOf(0), d.teamIndex()); // back to the smallest team

        LobbyData lobby = (LobbyData) template.lastBroadcast("LOBBY_UPDATE").data();
        assertEquals(3, lobby.teamCount());
        assertEquals(Integer.valueOf(0), lobby.players().get(3).teamIndex());
    }

    @Test
    void aReconnectingPlayerKeepsTheirTeam() {
        String room = openGame(2, choice(1, "Q", 20, 0));
        join(room, "c1", "Ann");
        JoinAck bo = join(room, "c2", "Bo");
        service.startGame(room, HOST_ID);

        service.handleDisconnect("c2");
        service.join(room, "c2-new", new JoinRequest(null, bo.reconnectToken()));
        assertEquals(Integer.valueOf(1), template.lastPrivate("c2-new", "/queue/join", JoinAck.class).teamIndex());
    }

    @Test
    void teamScoresAreAveragedAndShownOnReveal() {
        String room = openGame(2, choice(1, "Q", 20, 0));
        join(room, "c1", "Ann"); // team 0
        join(room, "c2", "Bo");  // team 1
        join(room, "c3", "Cy");  // team 0
        service.startGame(room, HOST_ID);
        service.submitAnswer(room, "c1", AnswerRequest.choice(0, 0)); // team 0: right
        service.submitAnswer(room, "c2", AnswerRequest.choice(0, 1)); // team 1: wrong
        service.submitAnswer(room, "c3", AnswerRequest.choice(0, 2)); // team 0: wrong

        List<TeamEntry> teams = reveal().teams();
        assertEquals(2, teams.size());
        TeamEntry first = teams.get(0);
        assertEquals(0, first.teamIndex());
        assertEquals(1, first.rank());
        assertEquals(2, first.memberCount());
        // one of two players scored ~1000 -> the team averages about half of that
        assertTrue(first.score() >= 450 && first.score() <= 500);
        assertEquals(0, teams.get(1).score());
        assertEquals(2, teams.get(1).rank());

        assertEquals(Integer.valueOf(0), reveal().leaderboard().get(0).teamIndex());
    }

    @Test
    void finishedDataIncludesTeamsOnlyInTeamMode() {
        String room = openGame(2, choice(1, "Q", 20, 0));
        join(room, "c1", "Ann");
        service.startGame(room, HOST_ID);
        service.revealNow(room, HOST_ID);
        service.nextQuestion(room, HOST_ID);
        FinishedData finished = (FinishedData) template.lastBroadcast("FINISHED").data();
        assertEquals(2, finished.teams().size());
        assertEquals(1, finished.teams().get(0).memberCount() + finished.teams().get(1).memberCount());

        String solo = openGame(null, choice(1, "Q", 20, 0));
        join(solo, "s1", "Zed");
        service.startGame(solo, HOST_ID);
        service.revealNow(solo, HOST_ID);
        service.nextQuestion(solo, HOST_ID);
        assertTrue(((FinishedData) template.lastBroadcast("FINISHED").data()).teams().isEmpty());
    }

    // ---------- pure rules ----------

    @Test
    void answerNormalizationIsForgiving() {
        assertEquals("cafe", GameLogic.normalizeAnswer("  Café! "));
        assertEquals("new york", GameLogic.normalizeAnswer("New   York."));
        assertTrue(GameLogic.matchesAnyAnswer("NEW YORK", List.of("Boston", "new york")));
        assertFalse(GameLogic.matchesAnyAnswer("", List.of("")));
        assertFalse(GameLogic.matchesAnyAnswer("york", List.of("new york")));
    }

    @Test
    void pickTeamChoosesTheSmallestTeam() {
        assertEquals(0, GameLogic.pickTeam(new int[] {0, 0, 0}));
        assertEquals(1, GameLogic.pickTeam(new int[] {2, 1, 2}));
        assertEquals(2, GameLogic.pickTeam(new int[] {3, 3, 1, 1}));
    }

    @Test
    void tiedTeamsShareARank() {
        Player a = new Player("a", "t", "Ann", "c1");
        Player b = new Player("b", "t", "Ben", "c2");
        a.setTeamIndex(0);
        b.setTeamIndex(1);
        a.award(300);
        b.award(300);

        List<TeamEntry> teams = GameLogic.buildTeamLeaderboard(List.of(a, b), 3, Map.of());
        assertEquals(1, teams.get(0).rank());
        assertEquals(1, teams.get(1).rank());
        assertEquals(3, teams.get(2).rank()); // the empty third team
        assertEquals(0, teams.get(2).memberCount());
        assertNotNull(teams.get(2));
    }
}