package com.quizapp.dto.request;

/** Body of PATCH /api/quizzes/{id}/visibility. */
public record VisibilityRequest(Boolean isPublic) {}