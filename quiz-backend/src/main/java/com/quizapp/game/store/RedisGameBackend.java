package com.quizapp.game.store;

import com.quizapp.game.GameException;
import com.quizapp.game.model.GameSession;
import com.quizapp.game.model.GameState;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Everything GameRegistry needs from Redis (only exists when game.store=redis).
 *
 * Keys (all under "qontrol:"):
 *   game:{code}     the whole GameSession, serialized, with a TTL that every save refreshes
 *   rooms           set of live room codes
 *   host:{userId}   set of room codes a host has open
 *   conn            hash: STOMP connection id -> room code
 *   deadlines       sorted set: room code scored by when its open question ends
 *   lock:{code}     short-lived lock held while one instance is changing a game
 */
@Component
@ConditionalOnProperty(name = "game.store", havingValue = "redis")
public class RedisGameBackend {

    private static final Logger log = LoggerFactory.getLogger(RedisGameBackend.class);

    private static final String GAME = "qontrol:game:";
    private static final String ROOMS = "qontrol:rooms";
    private static final String HOST = "qontrol:host:";
    private static final String CONN = "qontrol:conn";
    private static final String DEADLINES = "qontrol:deadlines";
    private static final String LOCK = "qontrol:lock:";

    /** A game nobody touches for this long disappears from Redis by itself. */
    private static final Duration GAME_TTL = Duration.ofHours(4);
    private static final Duration CONN_TTL = Duration.ofHours(6);
    /** Longer than any single game operation; the lock frees itself if an instance dies mid-operation. */
    private static final Duration LOCK_TTL = Duration.ofSeconds(10);
    private static final long LOCK_WAIT_MS = 5_000;

    /**
     * How long past a question's deadline before ANY instance steps in and closes it. The
     * instance that opened the question normally closes it first, on its own timer; this is the
     * safety net for when that instance restarted or died.
     */
    static final long RECOVERY_DELAY_MS = 2_000;

    private static final DefaultRedisScript<Long> UNLOCK = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);

    private final StringRedisTemplate redis;

    public RedisGameBackend(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @PostConstruct
    void announce() {
        log.info("Live game state is stored in Redis: several backend instances can share games");
    }

    // ----- games -----

    /** Stores a brand-new game. False if that room code is already taken. */
    public boolean createIfAbsent(GameSession session) {
        Boolean created = redis.opsForValue()
                .setIfAbsent(GAME + session.getRoomCode(), GameCodec.encode(session), GAME_TTL);
        if (!Boolean.TRUE.equals(created)) {
            return false;
        }
        redis.opsForSet().add(ROOMS, session.getRoomCode());
        redis.opsForSet().add(HOST + session.getHostUserId(), session.getRoomCode());
        return true;
    }

    /** The stored game, or null when it does not exist (or was written by an incompatible version). */
    public GameSession load(String roomCode) {
        String value = redis.opsForValue().get(GAME + roomCode);
        if (value == null) {
            return null;
        }
        try {
            return GameCodec.decode(value, GameSession.class);
        } catch (IllegalStateException e) {
            log.warn("Dropping unreadable saved game {}", roomCode, e);
            delete(roomCode, null);
            return null;
        }
    }

    public void save(GameSession session) {
        String code = session.getRoomCode();
        redis.opsForValue().set(GAME + code, GameCodec.encode(session), GAME_TTL);
        if (session.getState() == GameState.QUESTION && !session.isPaused()) {
            redis.opsForZSet().add(DEADLINES, code, session.getQuestionEndsAtMs());
        } else {
            redis.opsForZSet().remove(DEADLINES, code);
        }
    }

    public void delete(String roomCode, Long hostUserId) {
        redis.delete(GAME + roomCode);
        redis.opsForSet().remove(ROOMS, roomCode);
        if (hostUserId != null) {
            redis.opsForSet().remove(HOST + hostUserId, roomCode);
        }
        redis.opsForZSet().remove(DEADLINES, roomCode);
        unbindRoom(roomCode);
    }

    public Set<String> codes() {
        Set<String> codes = redis.opsForSet().members(ROOMS);
        return codes == null ? Collections.emptySet() : codes;
    }

    /** Room codes a host has open. Entries whose game has expired are cleaned up on the way. */
    public List<String> codesOfHost(Long hostUserId) {
        Set<String> codes = redis.opsForSet().members(HOST + hostUserId);
        List<String> alive = new ArrayList<>();
        if (codes == null) {
            return alive;
        }
        for (String code : codes) {
            if (Boolean.TRUE.equals(redis.hasKey(GAME + code))) {
                alive.add(code);
            } else {
                redis.opsForSet().remove(HOST + hostUserId, code);
                redis.opsForSet().remove(ROOMS, code);
            }
        }
        return alive;
    }

    /** Rooms whose open question ended a while ago and still has not been closed. */
    public List<String> overdue(long nowMs) {
        Set<String> codes = redis.opsForZSet().rangeByScore(DEADLINES, 0, nowMs - RECOVERY_DELAY_MS);
        return codes == null ? List.of() : new ArrayList<>(codes);
    }

    // ----- connections -----

    public void bind(String connectionId, String roomCode) {
        redis.opsForHash().put(CONN, connectionId, roomCode);
        redis.expire(CONN, CONN_TTL);
    }

    public void unbind(String connectionId) {
        redis.opsForHash().delete(CONN, connectionId);
    }

    public String roomOf(String connectionId) {
        Object room = redis.opsForHash().get(CONN, connectionId);
        return room == null ? null : room.toString();
    }

    private void unbindRoom(String roomCode) {
        Map<Object, Object> all = redis.opsForHash().entries(CONN);
        for (Map.Entry<Object, Object> entry : all.entrySet()) {
            if (roomCode.equals(String.valueOf(entry.getValue()))) {
                redis.opsForHash().delete(CONN, entry.getKey());
            }
        }
    }

    // ----- lock -----

    /** Waits for the game's lock and returns the token needed to release it. */
    public String lock(String roomCode) {
        String key = LOCK + roomCode;
        String token = UUID.randomUUID().toString();
        long giveUpAt = System.currentTimeMillis() + LOCK_WAIT_MS;
        while (true) {
            if (Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, token, LOCK_TTL))) {
                return token;
            }
            if (System.currentTimeMillis() > giveUpAt) {
                throw new GameException("BUSY", "The game is busy, please try again");
            }
            try {
                Thread.sleep(5);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new GameException("BUSY", "The game is busy, please try again");
            }
        }
    }

    public void unlock(String roomCode, String token) {
        redis.execute(UNLOCK, List.of(LOCK + roomCode), token);
    }
}