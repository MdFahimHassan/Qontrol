package com.quizapp.game.model;

public record GameOption(int index, String text, boolean correct) implements java.io.Serializable {}