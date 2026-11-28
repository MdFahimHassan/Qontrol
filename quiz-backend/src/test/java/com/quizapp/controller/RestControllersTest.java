package com.quizapp.controller;

import com.quizapp.dto.response.AuthResponse;
import com.quizapp.dto.response.PublicQuizPage;
import com.quizapp.dto.response.QuizResponse;
import com.quizapp.entity.User;
import com.quizapp.exception.GlobalExceptionHandler;
import com.quizapp.exception.ResourceNotFoundException;
import com.quizapp.exception.UnauthorizedAccessException;
import com.quizapp.exception.UserAlreadyExistsException;
import com.quizapp.game.GameDtos.CreateGameResponse;
import com.quizapp.game.GameDtos.GameStatusResponse;
import com.quizapp.game.GameException;
import com.quizapp.game.controller.GameRestController;
import com.quizapp.game.service.GameService;
import com.quizapp.security.UserPrincipal;
import com.quizapp.service.AuthService;
import com.quizapp.service.QuizService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The REST layer on its own: request validation, status codes and the shape of error bodies.
 * The services are mocks, so no database and no Spring context are needed. (Who may call which
 * URL is decided by SecurityConfig, which is not part of this test.)
 */
class RestControllersTest {

    private AuthService authService;
    private QuizService quizService;
    private GameService gameService;
    private MockMvc mvc;
    private final User me = User.builder().id(5L).username("sam").email("sam@example.com").build();

    @BeforeEach
    void setUp() {
        authService = Mockito.mock(AuthService.class);
        quizService = Mockito.mock(QuizService.class);
        gameService = Mockito.mock(GameService.class);
        mvc = MockMvcBuilders
                .standaloneSetup(new AuthController(authService), new QuizController(quizService),
                        new GameRestController(gameService, quizService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();
        // What the JWT filter would have put there for a logged-in host.
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(new UserPrincipal(me), null, List.of()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

    private static final String VALID_QUIZ = """
            {"title":"Capitals","questions":[{"questionText":"France?","timeLimitSeconds":20,"points":1000,
              "options":[{"optionText":"Paris","isCorrect":true},{"optionText":"Rome","isCorrect":false}]}]}""";

    // ---------------------------------------------------------------- auth

    @Test
    void registeringReturns201WithTheToken() throws Exception {
        when(authService.register(any())).thenReturn(new AuthResponse("jwt-token", 5L, "sam", "sam@example.com"));

        mvc.perform(post("/api/auth/register").contentType(JSON)
                        .content("{\"username\":\"sam\",\"email\":\"sam@example.com\",\"password\":\"secret1\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.token").value("jwt-token"))
                .andExpect(jsonPath("$.username").value("sam"));
    }

    @Test
    void aTooShortPasswordIsRejectedWithAReadableMessage() throws Exception {
        mvc.perform(post("/api/auth/register").contentType(JSON)
                        .content("{\"username\":\"sam\",\"email\":\"sam@example.com\",\"password\":\"abc\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Password must be between 6 and 72 characters"))
                .andExpect(jsonPath("$.errors.password").exists())
                .andExpect(jsonPath("$.path").value("/api/auth/register"));
        verify(authService, never()).register(any());
    }

    @Test
    void anInvalidEmailAndMissingFieldsAreRejected() throws Exception {
        mvc.perform(post("/api/auth/register").contentType(JSON).content("{\"email\":\"nope\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.username").exists())
                .andExpect(jsonPath("$.errors.email").exists())
                .andExpect(jsonPath("$.errors.password").exists());
    }

    @Test
    void aTakenUsernameIs409() throws Exception {
        when(authService.register(any())).thenThrow(new UserAlreadyExistsException("Username is already taken"));
        mvc.perform(post("/api/auth/register").contentType(JSON)
                        .content("{\"username\":\"sam\",\"email\":\"sam@example.com\",\"password\":\"secret1\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Username is already taken"));
    }

    @Test
    void aWrongPasswordIs401WithoutSayingWhichPartWasWrong() throws Exception {
        when(authService.login(any())).thenThrow(new BadCredentialsException("internal detail"));
        mvc.perform(post("/api/auth/login").contentType(JSON)
                        .content("{\"email\":\"sam@example.com\",\"password\":\"wrong\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid email or password"));
    }

    @Test
    void brokenJsonGetsAFriendlyError() throws Exception {
        mvc.perform(post("/api/auth/login").contentType(JSON).content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("The request body is missing or isn't valid JSON."));
    }

    @Test
    void anUnexpectedFailureNeverLeaksDetails() throws Exception {
        when(authService.login(any())).thenThrow(new IllegalStateException("jdbc:postgresql://secret-host/db"));
        mvc.perform(post("/api/auth/login").contentType(JSON)
                        .content("{\"email\":\"sam@example.com\",\"password\":\"secret1\"}"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value("Something went wrong on our side. Please try again."));
    }

    // ---------------------------------------------------------------- quizzes

    @Test
    void creatingAQuizReturns201() throws Exception {
        when(quizService.createQuiz(any(), eq(me))).thenReturn(QuizResponse.builder().id(9L).title("Capitals").build());
        mvc.perform(post("/api/quizzes").contentType(JSON).content(VALID_QUIZ))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(9))
                .andExpect(jsonPath("$.title").value("Capitals"));
    }

    @Test
    void aQuizNeedsATitleAndAtLeastOneQuestion() throws Exception {
        mvc.perform(post("/api/quizzes").contentType(JSON).content("{\"questions\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.title").value("Quiz title is required"))
                .andExpect(jsonPath("$.errors.questions").value("Quiz must contain at least one question"));
        verify(quizService, never()).createQuiz(any(), any());
    }

    @Test
    void questionLimitsAreChecked() throws Exception {
        String tooFast = """
                {"title":"T","questions":[{"questionText":"Q","timeLimitSeconds":1,"points":1000,
                  "options":[{"optionText":"a","isCorrect":true}]}]}""";
        mvc.perform(post("/api/quizzes").contentType(JSON).content(tooFast))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Time limit must be at least 5 seconds"));
    }

    @Test
    void anImageUrlMustBeHttp() throws Exception {
        String badImage = """
                {"title":"T","questions":[{"questionText":"Q","imageUrl":"javascript:alert(1)","timeLimitSeconds":20,
                  "points":1000,"options":[{"optionText":"a","isCorrect":true}]}]}""";
        mvc.perform(post("/api/quizzes").contentType(JSON).content(badImage))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Image URL must start with http:// or https://"));
    }

    @Test
    void someoneElsesQuizIs403AndAMissingOneIs404() throws Exception {
        when(quizService.getQuizById(eq(1L), any())).thenThrow(new UnauthorizedAccessException("Not your quiz"));
        when(quizService.getQuizById(eq(2L), any())).thenThrow(new ResourceNotFoundException("Quiz not found"));

        mvc.perform(get("/api/quizzes/1")).andExpect(status().isForbidden());
        mvc.perform(get("/api/quizzes/2")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Quiz not found"));
        mvc.perform(get("/api/quizzes/abc")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid value for 'id'."));
    }

    @Test
    void listingMyQuizzesAndDeletingOne() throws Exception {
        when(quizService.getMyQuizzes(me)).thenReturn(List.of(QuizResponse.builder().id(1L).title("A").build()));
        mvc.perform(get("/api/quizzes/my"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].title").value("A"));

        mvc.perform(delete("/api/quizzes/1")).andExpect(status().isNoContent());
        verify(quizService).deleteQuiz(1L, me);
    }

    @Test
    void theLibraryUsesDefaultsAndPassesSearchThrough() throws Exception {
        when(quizService.getPublicQuizzes(any(), anyInt(), anyInt()))
                .thenReturn(new PublicQuizPage(List.of(), 0, 0, 0));

        mvc.perform(get("/api/quizzes/public")).andExpect(status().isOk());
        verify(quizService).getPublicQuizzes(null, 0, 12);

        mvc.perform(get("/api/quizzes/public").param("search", "geo").param("page", "2").param("size", "6"))
                .andExpect(status().isOk());
        verify(quizService).getPublicQuizzes("geo", 2, 6);
    }

    @Test
    void copyingAQuizReturns201() throws Exception {
        when(quizService.copyQuiz(7L, me)).thenReturn(QuizResponse.builder().id(70L).title("Copy").build());
        mvc.perform(post("/api/quizzes/7/copy"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(70));
    }

    @Test
    void visibilityNeedsAnExplicitFlag() throws Exception {
        mvc.perform(patch("/api/quizzes/1/visibility").contentType(JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("isPublic is required"));

        when(quizService.setVisibility(1L, true, me)).thenReturn(QuizResponse.builder().id(1L).isPublic(true).build());
        mvc.perform(patch("/api/quizzes/1/visibility").contentType(JSON).content("{\"isPublic\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isPublic").value(true));
    }

    // ---------------------------------------------------------------- live games (REST part)

    @Test
    void openingALobbyReturns201WithThePin() throws Exception {
        QuizResponse quiz = QuizResponse.builder().id(3L).title("Capitals").build();
        when(quizService.getOwnedQuiz(3L, me)).thenReturn(quiz);
        when(gameService.createGame(quiz, me, 2)).thenReturn(new CreateGameResponse("123456", "Capitals", 4, 2));

        mvc.perform(post("/api/games").contentType(JSON).content("{\"quizId\":3,\"teamCount\":2}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.roomCode").value("123456"))
                .andExpect(jsonPath("$.teamCount").value(2));
    }

    @Test
    void aLobbyNeedsAQuizId() throws Exception {
        mvc.perform(post("/api/games").contentType(JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("quizId is required"));
        verify(gameService, never()).createGame(any(), any(), any());
    }

    @Test
    void youCannotHostSomeoneElsesQuiz() throws Exception {
        when(quizService.getOwnedQuiz(eq(3L), any())).thenThrow(new UnauthorizedAccessException("Not your quiz"));
        mvc.perform(post("/api/games").contentType(JSON).content("{\"quizId\":3}"))
                .andExpect(status().isForbidden());
        verify(gameService, never()).createGame(any(), any(), any());
    }

    @Test
    void tooManyOpenGamesIs429() throws Exception {
        QuizResponse quiz = QuizResponse.builder().id(3L).build();
        when(quizService.getOwnedQuiz(anyLong(), any())).thenReturn(quiz);
        when(gameService.createGame(any(), any(), any())).thenThrow(new GameException("TOO_MANY_GAMES", "End one first"));
        mvc.perform(post("/api/games").contentType(JSON).content("{\"quizId\":3}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.message").value("End one first"));
    }

    @Test
    void theJoinScreenCanCheckARoomWithoutLoggingIn() throws Exception {
        SecurityContextHolder.clearContext(); // players have no account
        when(gameService.status("123456")).thenReturn(new GameStatusResponse("123456", "LOBBY", "Capitals", 3));
        when(gameService.status("000000")).thenThrow(new GameException("ROOM_NOT_FOUND", "No game found with that code"));

        mvc.perform(get("/api/games/123456/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("LOBBY"))
                .andExpect(jsonPath("$.playerCount").value(3));
        mvc.perform(get("/api/games/000000/status"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("No game found with that code"));
    }
}