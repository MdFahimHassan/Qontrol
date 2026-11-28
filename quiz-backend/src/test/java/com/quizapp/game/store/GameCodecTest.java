package com.quizapp.game.store;

import com.quizapp.entity.QuestionType;
import com.quizapp.game.GameDtos.AnswerResult;
import com.quizapp.game.GameDtos.GameEvent;
import com.quizapp.game.GameDtos.LeaderboardEntry;
import com.quizapp.game.GameDtos.RevealData;
import com.quizapp.game.model.GameOption;
import com.quizapp.game.model.GameQuestion;
import com.quizapp.game.model.GameSession;
import com.quizapp.game.model.GameState;
import com.quizapp.game.model.Player;
import com.quizapp.game.model.PlayerAnswer;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A game must survive being written to Redis and read back unchanged. No Redis needed here. */
class GameCodecTest {

    private static GameSession midGameSession() {
        GameQuestion q = new GameQuestion(1L, "Capital of France?", null, QuestionType.MULTIPLE_CHOICE, 20, 1000,
                List.of(new GameOption(0, "Paris", true), new GameOption(1, "Rome", false)));
        GameSession session = new GameSession("123456", 7L, 3L, "Geography", List.of(q), 2);

        Player ann = new Player("p1", "token-1", "Ann", "conn-1");
        ann.setTeamIndex(0);
        ann.award(900);
        ann.setLastResult(new AnswerResult(0, true, true, 900, 900, 1));
        session.addPlayer(ann);
        session.addPlayer(new Player("p2", "token-2", "Ben", "conn-2"));

        session.beginQuestion(0, 1_000L, 21_000L);
        session.getCurrentAnswers().put("p1", new PlayerAnswer(0, null, 1200L, true, 900));
        session.pause(8_000L);
        session.setLastEvent(new GameEvent("REVEAL", new RevealData(0, "MULTIPLE_CHOICE", 0, List.of(),
                new int[] {1, 0}, 1, 1,
                List.of(new LeaderboardEntry(1, "p1", "Ann", 900, 900, 1, 0)), List.of(), true)));
        return session;
    }

    @Test
    void aGameSurvivesTheRoundTrip() {
        GameSession copy = GameCodec.decode(GameCodec.encode(midGameSession()), GameSession.class);

        assertEquals("123456", copy.getRoomCode());
        assertEquals(7L, copy.getHostUserId());
        assertEquals("Geography", copy.getQuizTitle());
        assertEquals(2, copy.getTeamCount());
        assertEquals(GameState.QUESTION, copy.getState());
        assertEquals(0, copy.getCurrentQuestionIndex());
        assertEquals(21_000L, copy.getQuestionEndsAtMs());
        assertTrue(copy.isPaused());
        assertEquals(8_000L, copy.getPausedRemainingMs());
        assertEquals("Paris", copy.currentQuestion().options().get(0).text());
        assertEquals(0, copy.currentQuestion().correctIndex());
    }

    @Test
    void playersAnswersAndLastEventComeBack() {
        GameSession copy = GameCodec.decode(GameCodec.encode(midGameSession()), GameSession.class);

        assertEquals(2, copy.playerCount());
        Player ann = copy.findPlayerByToken("token-1");
        assertNotNull(ann);
        assertEquals("Ann", ann.getNickname());
        assertEquals(900, ann.getScore());
        assertEquals(1, ann.getCorrectCount());
        assertEquals(0, ann.getTeamIndex());
        assertEquals(900, ann.getLastResult().pointsAwarded());
        assertEquals(ann, copy.findPlayerByConnection("conn-1"));
        assertEquals(1200L, copy.getCurrentAnswers().get("p1").elapsedMs());

        RevealData reveal = (RevealData) copy.getLastEvent().data();
        assertArrayEquals(new int[] {1, 0}, reveal.optionCounts());
        assertEquals("Ann", reveal.leaderboard().get(0).nickname());
    }

    @Test
    void aDiscardedFlagIsNotSaved() {
        GameSession session = midGameSession();
        session.discard();
        assertFalse(GameCodec.decode(GameCodec.encode(session), GameSession.class).isDiscarded());
    }

    @Test
    void outboundMessagesRoundTrip() {
        Outbound out = new Outbound("/topic/room/123456", null, new GameEvent("QUESTION", "hello"));
        Outbound copy = GameCodec.decode(GameCodec.encode(out), Outbound.class);
        assertEquals("/topic/room/123456", copy.destination());
        assertEquals(new GameEvent("QUESTION", "hello"), copy.payload());
    }

    @Test
    void classesOutsideTheAllowListAreRefused() {
        // Anything that is not ours or a basic java type must never be created from Redis data.
        String sneaky = GameCodec.encode(new Outbound("/x", null, new AtomicInteger(5)));
        assertThrows(IllegalStateException.class, () -> GameCodec.decode(sneaky, Outbound.class));
    }

    @Test
    void garbageIsRejectedCleanly() {
        assertThrows(IllegalStateException.class, () -> GameCodec.decode("not base64 !!", GameSession.class));
        assertThrows(IllegalStateException.class, () -> GameCodec.decode("AAAA", GameSession.class));
    }
}