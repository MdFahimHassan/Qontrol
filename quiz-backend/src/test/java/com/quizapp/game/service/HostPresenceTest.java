package com.quizapp.game.service;

import com.quizapp.dto.response.OptionResponse;
import com.quizapp.dto.response.QuestionResponse;
import com.quizapp.dto.response.QuizResponse;
import com.quizapp.entity.QuestionType;
import com.quizapp.entity.User;
import com.quizapp.game.GameDtos.CancelledData;
import com.quizapp.game.GameDtos.GameEvent;
import com.quizapp.game.GameDtos.HostStatusData;
import com.quizapp.game.GameDtos.JoinRequest;
import com.quizapp.game.GameDtos.SyncData;
import com.quizapp.game.GameException;
import com.quizapp.game.model.GameSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What players are told when the host's browser goes away and comes back. */
class HostPresenceTest {

    private static final long HOST_ID = 1L;

    private GameServiceTest.RecordingTemplate template;
    private GameRegistry registry;
    private GameService service;
    private final User host = User.builder().id(HOST_ID).build();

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

    private String openGameWithOnePlayer() {
        List<OptionResponse> options = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            options.add(OptionResponse.builder().optionText("option " + i).isCorrect(i == 0).build());
        }
        QuestionResponse q = QuestionResponse.builder().id(1L).questionText("Q").timeLimitSeconds(20)
                .points(1000).type(QuestionType.MULTIPLE_CHOICE).options(options).build();
        QuizResponse quiz = QuizResponse.builder().id(7L).title("Quiz").questions(List.of(q)).build();
        String room = service.createGame(quiz, host).roomCode();
        service.join(room, "p1", new JoinRequest("Ann", null));
        return room;
    }

    private boolean lastHostStatus() {
        GameEvent event = template.lastBroadcast("HOST_STATUS");
        assertNotNull(event, "no HOST_STATUS was broadcast");
        return ((HostStatusData) event.data()).connected();
    }

    @Test
    void playersAreToldWhenTheHostDropsAndWhenTheyReturn() {
        String room = openGameWithOnePlayer();
        service.sync(room, "host-user", HOST_ID, "tab-1");
        assertNull(template.lastBroadcast("HOST_STATUS")); // arriving the first time is not news

        service.handleDisconnect("tab-1");
        assertFalse(lastHostStatus());

        service.sync(room, "host-user", HOST_ID, "tab-2");
        assertTrue(lastHostStatus());
    }

    @Test
    void aPlayerWhoRefreshesWhileTheHostIsAwayLearnsAboutIt() {
        String room = openGameWithOnePlayer();
        service.sync(room, "host-user", HOST_ID, "tab-1");

        service.sync(room, "p1", null);
        assertTrue(template.lastPrivate("p1", "/queue/sync", SyncData.class).hostConnected());

        service.handleDisconnect("tab-1");
        service.sync(room, "p1", null);
        assertFalse(template.lastPrivate("p1", "/queue/sync", SyncData.class).hostConnected());
    }

    @Test
    void closingAnOlderHostTabDoesNotCountAsLeaving() {
        String room = openGameWithOnePlayer();
        service.sync(room, "host-user", HOST_ID, "old-tab");
        service.sync(room, "host-user", HOST_ID, "new-tab"); // host refreshed or opened a second tab

        service.handleDisconnect("old-tab");
        assertNull(template.lastBroadcast("HOST_STATUS"));
        assertTrue(template.lastPrivate("host-user", "/queue/sync", SyncData.class).hostConnected());
    }

    @Test
    void aGameWhoseHostNeverReturnsIsClosedForEveryone() {
        String room = openGameWithOnePlayer();
        service.sync(room, "host-user", HOST_ID, "tab-1");
        service.handleDisconnect("tab-1");

        // Away for a short while: the game stays.
        service.cleanupStaleGames();
        assertNotNull(registry.require(room));

        // Away for too long: players are told and the room is removed.
        GameSession session = registry.require(room);
        session.hostLeft(System.currentTimeMillis() - GameService.HOST_AWAY_TIMEOUT_MS - TimeUnit.SECONDS.toMillis(5));
        service.cleanupStaleGames();

        GameEvent cancelled = template.lastBroadcast("CANCELLED");
        assertNotNull(cancelled);
        assertTrue(((CancelledData) cancelled.data()).reason().contains("host"));
        assertEquals("ROOM_NOT_FOUND", assertThrows(GameException.class, () -> registry.require(room)).getCode());
    }

    @Test
    void aHostWhoComesBackInTimeKeepsTheGame() {
        String room = openGameWithOnePlayer();
        service.sync(room, "host-user", HOST_ID, "tab-1");
        service.handleDisconnect("tab-1");
        registry.require(room).hostLeft(System.currentTimeMillis() - GameService.HOST_AWAY_TIMEOUT_MS + 60_000);

        service.sync(room, "host-user", HOST_ID, "tab-2");
        service.cleanupStaleGames();

        assertNotNull(registry.require(room));
        assertFalse(registry.require(room).isHostAway());
    }
}