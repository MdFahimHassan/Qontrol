package com.quizapp.controller;

import com.quizapp.dto.request.CreateQuizRequest;
import com.quizapp.dto.request.VisibilityRequest;
import com.quizapp.dto.response.PublicQuizPage;
import com.quizapp.dto.response.QuizResponse;
import com.quizapp.exception.BadRequestException;
import com.quizapp.entity.User;
import com.quizapp.security.UserPrincipal;
import com.quizapp.service.QuizService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/quizzes")
@RequiredArgsConstructor
public class QuizController {

    private final QuizService quizService;

    @PostMapping
    public ResponseEntity<QuizResponse> createQuiz(@Valid @RequestBody CreateQuizRequest request,
                                                  @AuthenticationPrincipal UserPrincipal userPrincipal) {
        User currentUser = userPrincipal.getUser();
        QuizResponse response = quizService.createQuiz(request, currentUser);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping("/my")
    public ResponseEntity<List<QuizResponse>> getMyQuizzes(@AuthenticationPrincipal UserPrincipal userPrincipal) {
        User currentUser = userPrincipal.getUser();
        List<QuizResponse> responses = quizService.getMyQuizzes(currentUser);
        return ResponseEntity.ok(responses);
    }

    /** Browse the public library (summaries only: never questions or answers). */
    @GetMapping("/public")
    public ResponseEntity<PublicQuizPage> getPublicQuizzes(@RequestParam(required = false) String search,
                                                           @RequestParam(defaultValue = "0") int page,
                                                           @RequestParam(defaultValue = "12") int size) {
        return ResponseEntity.ok(quizService.getPublicQuizzes(search, page, size));
    }

    /** Copy a public quiz (or your own) into your account as a new private quiz. */
    @PostMapping("/{id}/copy")
    public ResponseEntity<QuizResponse> copyQuiz(@PathVariable Long id,
                                                 @AuthenticationPrincipal UserPrincipal userPrincipal) {
        QuizResponse response = quizService.copyQuiz(id, userPrincipal.getUser());
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    /** Owner publishes a quiz to the library or takes it back down. */
    @PatchMapping("/{id}/visibility")
    public ResponseEntity<QuizResponse> setVisibility(@PathVariable Long id,
                                                      @RequestBody VisibilityRequest request,
                                                      @AuthenticationPrincipal UserPrincipal userPrincipal) {
        if (request == null || request.isPublic() == null) {
            throw new BadRequestException("isPublic is required");
        }
        return ResponseEntity.ok(quizService.setVisibility(id, request.isPublic(), userPrincipal.getUser()));
    }

    @GetMapping("/{id}")
    public ResponseEntity<QuizResponse> getQuizById(@PathVariable Long id,
                                                    @AuthenticationPrincipal UserPrincipal userPrincipal) {
        QuizResponse response = quizService.getQuizById(id, userPrincipal.getUser());
        return ResponseEntity.ok(response);
    }

    @PutMapping("/{id}")
    public ResponseEntity<QuizResponse> updateQuiz(@PathVariable Long id,
                                                  @Valid @RequestBody CreateQuizRequest request,
                                                  @AuthenticationPrincipal UserPrincipal userPrincipal) {
        User currentUser = userPrincipal.getUser();
        QuizResponse response = quizService.updateQuiz(id, request, currentUser);
        return ResponseEntity.ok(response);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteQuiz(@PathVariable Long id,
                                            @AuthenticationPrincipal UserPrincipal userPrincipal) {
        User currentUser = userPrincipal.getUser();
        quizService.deleteQuiz(id, currentUser);
        return ResponseEntity.noContent().build();
    }
}