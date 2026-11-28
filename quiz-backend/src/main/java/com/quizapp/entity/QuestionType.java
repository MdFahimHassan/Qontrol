package com.quizapp.entity;

/**
 * How a question is answered.
 *  - MULTIPLE_CHOICE: 2-6 options, exactly one correct.
 *  - TRUE_FALSE:      exactly 2 options (True / False), exactly one correct.
 *  - TYPE_ANSWER:     players type the answer; every stored option is an accepted answer.
 */
public enum QuestionType {
    MULTIPLE_CHOICE,
    TRUE_FALSE,
    TYPE_ANSWER;

    /** Quizzes saved before question types existed have no type: they are multiple choice. */
    public static QuestionType orDefault(QuestionType type) {
        return type == null ? MULTIPLE_CHOICE : type;
    }
}