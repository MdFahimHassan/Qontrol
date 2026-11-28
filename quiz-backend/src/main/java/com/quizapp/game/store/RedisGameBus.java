package com.quizapp.game.store;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

/**
 * Carries messages for browsers between backend instances.
 *
 * Spring's built-in STOMP broker only knows about the browsers connected to its own instance.
 * With several instances, a game running on one would never reach players connected to another.
 * So instead of sending to its local broker, GameService publishes every message here; EVERY
 * instance (including the sender) receives it from Redis and hands it to its local broker, which
 * reaches the browsers connected to that instance. Instances without the addressed user simply
 * find nobody to deliver to.
 */
@Component
@ConditionalOnProperty(name = "game.store", havingValue = "redis")
public class RedisGameBus {

    private static final Logger log = LoggerFactory.getLogger(RedisGameBus.class);
    static final String CHANNEL = "qontrol:out";

    private final StringRedisTemplate redis;
    private final RedisConnectionFactory connectionFactory;
    private final SimpMessagingTemplate messaging;
    private RedisMessageListenerContainer container;

    public RedisGameBus(StringRedisTemplate redis, RedisConnectionFactory connectionFactory,
                        SimpMessagingTemplate messaging) {
        this.redis = redis;
        this.connectionFactory = connectionFactory;
        this.messaging = messaging;
    }

    @PostConstruct
    public void start() {
        container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        // Deliver on the listener's own thread, one message at a time: the default runs every
        // message on a new thread, which could reorder QUESTION / ANSWER_COUNT / REVEAL.
        container.setTaskExecutor(Runnable::run);
        container.addMessageListener(
                (message, pattern) -> deliver(new String(message.getBody(), StandardCharsets.UTF_8)),
                new ChannelTopic(CHANNEL));
        container.afterPropertiesSet();
        container.start();
    }

    @PreDestroy
    public void stop() {
        if (container != null) {
            container.stop();
        }
    }

    public void topic(String destination, Object payload) {
        send(new Outbound(destination, null, payload));
    }

    public void user(String user, String destination, Object payload) {
        send(new Outbound(destination, user, payload));
    }

    private void send(Outbound outbound) {
        redis.convertAndSend(CHANNEL, GameCodec.encode(outbound));
    }

    private void deliver(String body) {
        try {
            Outbound outbound = GameCodec.decode(body, Outbound.class);
            if (outbound.user() == null) {
                messaging.convertAndSend(outbound.destination(), outbound.payload());
            } else {
                messaging.convertAndSendToUser(outbound.user(), outbound.destination(), outbound.payload());
            }
        } catch (Exception e) {
            log.warn("Could not deliver a game message", e);
        }
    }
}