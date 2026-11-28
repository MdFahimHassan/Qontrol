package com.quizapp.game.service;

import com.quizapp.dto.response.OptionResponse;
import com.quizapp.dto.response.QuestionResponse;
import com.quizapp.dto.response.QuizResponse;
import com.quizapp.entity.User;
import com.quizapp.game.GameDtos.AnswerRequest;
import com.quizapp.game.GameDtos.GameEvent;
import com.quizapp.game.GameDtos.GameStatusResponse;
import com.quizapp.game.GameDtos.JoinRequest;
import com.quizapp.game.service.GameServiceTest.RecordingTemplate;
import com.quizapp.game.store.RedisGameBackend;
import com.quizapp.game.store.RedisGameBus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Two GameService "instances" sharing one Redis, like two backend servers behind a load balancer.
 * Needs a Redis at localhost:6379 (override with TEST_REDIS_HOST / TEST_REDIS_PORT); skipped
 * when none is reachable, so a plain `./mvnw test` still passes without it.
 */
class RedisGameStoreTest {

    private static final long HOST_ID = 1L;
    private final User host = User.builder().id(HOST_ID).build();

    private LettuceConnectionFactory factory;
    private final RecordingTemplate templateA = new RecordingTemplate();
    private final RecordingTemplate templateB = new RecordingTemplate();
    private RedisGameBus busA;
    private RedisGameBus busB;
    private GameService instanceA;
    private GameService instanceB;

    @BeforeEach
    void connect() {
        String hostName = System.getenv().getOrDefault("TEST_REDIS_HOST", "localhost");
        int port = Integer.parseInt(System.getenv().getOrDefault("TEST_REDIS_PORT", "6379"));
        factory = new LettuceConnectionFactory(hostName, port);
        factory.afterPropertiesSet();
        try {
            factory.getConnection().ping();
        } catch (Exception e) {
            factory.destroy();
            factory = null;
            Assumptions.abort("No Redis reachable at " + hostName + ":" + port);
        }
        StringRedisTemplate redis = new StringRedisTemplate(factory);
        redis.afterPropertiesSet();

        busA = new RedisGameBus(redis, factory, templateA);
        busB = new RedisGameBus(redis, factory, templateB);
        busA.start();
        busB.start();
        instanceA = new GameService(new GameRegistry(new RedisGameBackend(redis)), templateA, busA);
        instanceB = new GameService(new GameRegistry(new RedisGameBackend(redis)), templateB, busB);
    }

    @AfterEach
    void disconnect() {
        if (factory == null) return;
        busA.stop();
        busB.stop();
        instanceA.shutdown();
        instanceB.shutdown();
        factory.destroy();
    }

    private static QuizResponse oneQuestionQuiz() {
        List<OptionResponse> options = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            options.add(OptionResponse.builder().optionText("option " + i).isCorrect(i == 2).build());
        }
        QuestionResponse q = QuestionResponse.builder().id(1L).questionText("Q").timeLimitSeconds(20)
                .points(1000).options(options).build();
        return QuizResponse.builder().id(7L).title("Shared quiz").questions(List.of(q)).build();
    }

    private static void waitFor(BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 60 && !condition.getAsBoolean(); i++) {
            Thread.sleep(50);
        }
        assertTrue(condition.getAsBoolean(), "timed out waiting for a message to arrive");
    }

    private static boolean sawBroadcast(RecordingTemplate template, String type) {
        return template.sent.stream().anyMatch(s -> s.user() == null
                && s.payload() instanceof GameEvent e && e.type().equals(type));
    }

    private static boolean sawPrivate(RecordingTemplate template, String user, String destination) {
        return template.sent.stream().anyMatch(s -> user.equals(s.user()) && destination.equals(s.destination()));
    }

    @Test
    void aGameCreatedOnOneInstanceIsVisibleAndPlayableOnAnother() throws InterruptedException {
        String room = instanceA.createGame(oneQuestionQuiz(), host).roomCode();

        // The other instance sees the lobby...
        GameStatusResponse status = instanceB.status(room);
        assertEquals("LOBBY", status.state());
        assertEquals(0, status.playerCount());

        // ...a player joins through it, and the first instance sees that player.
        instanceB.join(room, "conn-player", new JoinRequest("Ann", null));
        assertEquals(1, instanceA.status(room).playerCount());

        // The host (connected to A) starts; the player (connected to B) answers correctly.
        instanceA.startGame(room, HOST_ID);
        assertEquals("QUESTION", instanceB.status(room).state());
        instanceB.submitAnswer(room, "conn-player", AnswerRequest.choice(0, 2));

        // Everyone answered, so the question closed: both instances agree.
        assertEquals("REVEAL", instanceA.status(room).state());

        // Messages reach browsers on BOTH instances, whichever one produced them.
        waitFor(() -> sawBroadcast(templateA, "REVEAL") && sawBroadcast(templateB, "REVEAL"));
        waitFor(() -> sawPrivate(templateB, "conn-player", "/queue/answer-result"));

        instanceA.endGame(room, HOST_ID);
        waitFor(() -> sawBroadcast(templateB, "CANCELLED"));
    }

    @Test
    void aFinishedRoomCodeStopsExistingEverywhere() {
        String room = instanceA.createGame(oneQuestionQuiz(), host).roomCode();
        instanceA.endGame(room, HOST_ID);
        assertEquals("ROOM_NOT_FOUND", errorCode(() -> instanceB.status(room)));
    }

    private static String errorCode(Runnable action) {
        try {
            action.run();
            return null;
        } catch (com.quizapp.game.GameException e) {
            return e.getCode();
        }
    }
}