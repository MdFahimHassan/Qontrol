package com.quizapp.game.model;

/** optionIndex is -1 and text is set for type-the-answer; the reverse for choice questions. */
public record PlayerAnswer(int optionIndex, String text, long elapsedMs, boolean correct, int points) implements java.io.Serializable {}