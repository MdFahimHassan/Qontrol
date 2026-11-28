package com.quizapp.game.service;

import com.quizapp.game.GameException;
import com.quizapp.game.model.GameSession;
import com.quizapp.game.store.RedisGameBackend;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Home of every live game. The rest of the game code only talks to it through these methods,
 * so where the games actually live is decided here:
 *
 *  - in memory (default, game.store=memory): one backend instance, games vanish on restart;
 *  - in Redis (game.store=redis): games are saved to Redis after every change, so a restart
 *    loses nothing and several backend instances can serve the same games.
 *
 * Changing a game: ALWAYS go through run / call / runIfPresent. They hold the game's lock for
 * the whole action (a JVM monitor in memory mode; a Redis lock in Redis mode) and, in Redis
 * mode, load the freshest copy first and save it afterwards. A session object obtained from
 * require / find is only a read-only snapshot in Redis mode: changes to it are NOT saved.
 */
@Component
public class GameRegistry {

    private final RedisGameBackend redis; // null = in-memory mode

    private final ConcurrentHashMap<String, GameSession> sessions = new ConcurrentHashMap<>();
    /** STOMP principal name -> room code, so a disconnect can find its game (memory mode). */
    private final ConcurrentHashMap<String, String> connectionRooms = new ConcurrentHashMap<>();
    /** Redis mode: stops threads of THIS instance from polling Redis against each other. */
    private final ConcurrentHashMap<String, ReentrantLock> localLocks = new ConcurrentHashMap<>();
    /** Redis mode: the game the current thread is working on, so nested calls reuse it. */
    private final ThreadLocal<GameSession> active = new ThreadLocal<>();
    private final SecureRandom random = new SecureRandom();

    /** In-memory registry (also what the unit tests use). */
    public GameRegistry() {
        this.redis = null;
    }

    /** Registry whose games live in Redis (used directly by the Redis tests). */
    public GameRegistry(RedisGameBackend backend) {
        this.redis = backend;
    }

    @Autowired
    public GameRegistry(ObjectProvider<RedisGameBackend> backend) {
        this(backend.getIfAvailable());
    }

    public boolean usesRedis() {
        return redis != null;
    }

    // =====================================================================
    // Creating, finding, removing
    // =====================================================================

    public GameSession create(Function<String, GameSession> factory) {
        for (int attempt = 0; attempt < 50; attempt++) {
            String code = GameLogic.generateRoomCode(random);
            GameSession session = factory.apply(code);
            boolean stored = redis == null
                    ? sessions.putIfAbsent(code, session) == null
                    : redis.createIfAbsent(session);
            if (stored) {
                return session;
            }
        }
        throw new GameException("NO_FREE_ROOM", "Could not allocate a room code, try again");
    }

    /** A snapshot in Redis mode (see class comment). */
    public Optional<GameSession> find(String roomCode) {
        if (roomCode == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(redis == null ? sessions.get(roomCode) : redis.load(roomCode));
    }

    /** A snapshot in Redis mode (see class comment). */
    public GameSession require(String roomCode) {
        return find(roomCode).orElseThrow(() ->
                new GameException("ROOM_NOT_FOUND", "No game found with that code"));
    }

    /** Room codes of every live game. */
    public List<String> codes() {
        return redis == null ? new ArrayList<>(sessions.keySet()) : new ArrayList<>(redis.codes());
    }

    public int size() {
        return codes().size();
    }

    /** Room codes the host currently has open. */
    public List<String> codesOfHost(Long hostUserId) {
        if (redis != null) {
            return redis.codesOfHost(hostUserId);
        }
        List<String> codes = new ArrayList<>();
        for (GameSession session : sessions.values()) {
            if (hostUserId.equals(session.getHostUserId())) {
                codes.add(session.getRoomCode());
            }
        }
        return codes;
    }

    /** Rooms whose open question should already have been closed (Redis mode; empty otherwise). */
    public List<String> overdueRooms(long nowMs) {
        return redis == null ? List.of() : redis.overdue(nowMs);
    }

    public void remove(String roomCode) {
        if (redis == null) {
            sessions.remove(roomCode);
            connectionRooms.values().removeIf(roomCode::equals);
            return;
        }
        GameSession current = active.get();
        GameSession target = current != null && current.getRoomCode().equals(roomCode)
                ? current : redis.load(roomCode);
        if (target != null) {
            target.discard(); // keeps the end of run() from saving it again
        }
        redis.delete(roomCode, target == null ? null : target.getHostUserId());
    }

    // =====================================================================
    // Working on one game, safely
    // =====================================================================

    /** Runs an action on a game under its lock. Throws ROOM_NOT_FOUND if there is no such game. */
    public void run(String roomCode, Consumer<GameSession> action) {
        call(roomCode, session -> {
            action.accept(session);
            return null;
        });
    }

    /** Like run, but quietly does nothing if the game no longer exists. */
    public void runIfPresent(String roomCode, Consumer<GameSession> action) {
        execute(roomCode, session -> {
            action.accept(session);
            return null;
        }, false);
    }

    /** Runs an action on a game under its lock and returns what it returns. */
    public <T> T call(String roomCode, Function<GameSession, T> action) {
        return execute(roomCode, action, true);
    }

    /** Read-only look at a game: no lock, and nothing is saved. */
    public <T> T view(String roomCode, Function<GameSession, T> reader) {
        GameSession session = require(roomCode);
        if (redis == null) {
            synchronized (session) {
                return reader.apply(session);
            }
        }
        return reader.apply(session);
    }

    private <T> T execute(String roomCode, Function<GameSession, T> action, boolean required) {
        if (redis == null) {
            Optional<GameSession> found = find(roomCode);
            if (found.isEmpty()) {
                if (required) {
                    throw new GameException("ROOM_NOT_FOUND", "No game found with that code");
                }
                return null;
            }
            GameSession session = found.get();
            synchronized (session) {
                return action.apply(session);
            }
        }
        return executeInRedis(roomCode, action, required);
    }

    private <T> T executeInRedis(String roomCode, Function<GameSession, T> action, boolean required) {
        if (roomCode == null) {
            if (required) {
                throw new GameException("ROOM_NOT_FOUND", "No game found with that code");
            }
            return null;
        }
        // Already working on this very game in this thread (an action calling run again).
        GameSession current = active.get();
        if (current != null && current.getRoomCode().equals(roomCode)) {
            return action.apply(current);
        }

        ReentrantLock local = localLocks.computeIfAbsent(roomCode, code -> new ReentrantLock());
        local.lock();
        String token = null;
        try {
            token = redis.lock(roomCode);
            GameSession session = redis.load(roomCode);
            if (session == null) {
                if (required) {
                    throw new GameException("ROOM_NOT_FOUND", "No game found with that code");
                }
                return null;
            }
            active.set(session);
            try {
                return action.apply(session);
            } finally {
                if (current == null) {
                    active.remove();
                } else {
                    active.set(current); // we were inside another game's action: step back out to it
                }
                // Saved even when the action threw: some actions touch() the game before they
                // reject a request, exactly like the in-memory version keeps that change.
                if (!session.isDiscarded()) {
                    redis.save(session);
                } else {
                    localLocks.remove(roomCode);
                }
            }
        } finally {
            if (token != null) {
                redis.unlock(roomCode, token);
            }
            local.unlock();
        }
    }

    // =====================================================================
    // Which room a connection is in
    // =====================================================================

    public void bind(String connectionId, String roomCode) {
        if (redis != null) {
            redis.bind(connectionId, roomCode);
        } else {
            connectionRooms.put(connectionId, roomCode);
        }
    }

    public void unbind(String connectionId) {
        if (connectionId == null) {
            return;
        }
        if (redis != null) {
            redis.unbind(connectionId);
        } else {
            connectionRooms.remove(connectionId);
        }
    }

    public String roomOf(String connectionId) {
        if (connectionId == null) {
            return null;
        }
        return redis != null ? redis.roomOf(connectionId) : connectionRooms.get(connectionId);
    }
}