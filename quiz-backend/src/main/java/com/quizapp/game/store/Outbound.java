package com.quizapp.game.store;

import java.io.Serializable;

/**
 * One message to deliver to browsers, as it travels between backend instances.
 * user == null: broadcast to a topic. Otherwise: private message to that STOMP user.
 */
public record Outbound(String destination, String user, Object payload) implements Serializable {}