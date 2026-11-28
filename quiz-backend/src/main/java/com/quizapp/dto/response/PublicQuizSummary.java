package com.quizapp.dto.response;

import java.time.LocalDateTime;

/** What the public library shows about a quiz. Deliberately has no questions or answers. */
public record PublicQuizSummary(Long id, String title, String description, String authorUsername,
                                int questionCount, LocalDateTime createdAt) {}