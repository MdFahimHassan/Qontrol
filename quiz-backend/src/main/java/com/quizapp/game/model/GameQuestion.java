package com.quizapp.game.model;

import com.quizapp.entity.QuestionType;

import java.util.ArrayList;
import java.util.List;

/** Immutable in-memory snapshot of a question, taken when the game is created. */
public record GameQuestion(Long id, String text, String imageUrl, QuestionType type,
                           int timeLimitSeconds, int points, List<GameOption> options)
        implements java.io.Serializable {

    public boolean isTyped() {
        return type == QuestionType.TYPE_ANSWER;
    }

    /** Index of the single correct option (multiple choice / true-false only). */
    public int correctIndex() {
        for (GameOption option : options) {
            if (option.correct()) {
                return option.index();
            }
        }
        throw new IllegalStateException("Question " + id + " has no correct option");
    }

    /** Texts that count as right: all options of a typed question, the correct option otherwise. */
    public List<String> acceptedAnswers() {
        List<String> answers = new ArrayList<>();
        for (GameOption option : options) {
            if (option.correct()) {
                answers.add(option.text());
            }
        }
        return answers;
    }
}