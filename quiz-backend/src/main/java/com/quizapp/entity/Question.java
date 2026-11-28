package com.quizapp.entity;

import jakarta.persistence.*;
import lombok.*;

import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "questions")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Question {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "quiz_id", nullable = false)
    private Quiz quiz;

    @Column(name = "question_text", columnDefinition = "TEXT", nullable = false)
    private String questionText;

    @Column(name = "image_url")
    private String imageUrl;

    // The column default lets Hibernate's `ddl-auto=update` add this to an existing table:
    // rows saved before question types existed become MULTIPLE_CHOICE.
    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(name = "question_type", length = 20, columnDefinition = "varchar(20) default 'MULTIPLE_CHOICE'")
    private QuestionType type = QuestionType.MULTIPLE_CHOICE;

    @Builder.Default
    @Column(name = "time_limit_seconds", nullable = false)
    private Integer timeLimitSeconds = 20;

    @Builder.Default
    @Column(nullable = false)
    private Integer points = 1000;

    @Builder.Default
    @OrderBy("id ASC")
    @OneToMany(mappedBy = "question", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    private List<Option> options = new ArrayList<>();

    public void addOption(Option option) {
        options.add(option);
        option.setQuestion(this);
    }

    public void removeOption(Option option) {
        options.remove(option);
        option.setQuestion(null);
    }
}