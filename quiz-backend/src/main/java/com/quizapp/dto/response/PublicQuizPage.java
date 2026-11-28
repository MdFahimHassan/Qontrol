package com.quizapp.dto.response;

import java.util.List;

public record PublicQuizPage(List<PublicQuizSummary> items, int page, int totalPages, long totalItems) {}