package com.quizapp.service;

import com.quizapp.dto.request.CreateOptionRequest;
import com.quizapp.dto.request.CreateQuestionRequest;
import com.quizapp.dto.request.CreateQuizRequest;
import com.quizapp.dto.response.OptionResponse;
import com.quizapp.dto.response.PublicQuizPage;
import com.quizapp.dto.response.PublicQuizSummary;
import com.quizapp.dto.response.QuestionResponse;
import com.quizapp.dto.response.QuizResponse;
import com.quizapp.entity.Option;
import com.quizapp.entity.QuestionType;
import com.quizapp.entity.Question;
import com.quizapp.entity.Quiz;
import com.quizapp.entity.User;
import com.quizapp.exception.BadRequestException;
import com.quizapp.exception.ResourceNotFoundException;
import com.quizapp.exception.UnauthorizedAccessException;
import com.quizapp.repository.QuizRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class QuizService {

    /** Stops one account from filling the database by copying library quizzes forever. */
    static final int MAX_QUIZZES_PER_USER = 100;
    static final int MAX_PUBLIC_PAGE_SIZE = 24;
    private static final int MAX_SEARCH_LENGTH = 100;

    private final QuizRepository quizRepository;

    @Transactional
    public QuizResponse createQuiz(CreateQuizRequest request, User currentUser) {
        validateQuestions(request);
        Quiz quiz = Quiz.builder()
                .title(request.getTitle())
                .description(request.getDescription())
                .createdBy(currentUser)
                .questions(new ArrayList<>())
                .build();

        if (request.getQuestions() != null) {
            for (CreateQuestionRequest qDto : request.getQuestions()) {
                quiz.addQuestion(buildQuestion(qDto));
            }
        }

        Quiz savedQuiz = quizRepository.save(quiz);
        return mapToQuizResponse(savedQuiz);
    }

    @Transactional(readOnly = true)
    public List<QuizResponse> getMyQuizzes(User currentUser) {
        List<Quiz> quizzes = quizRepository.findByCreatedById(currentUser.getId());
        return quizzes.stream()
                .map(this::mapToQuizResponse)
                .collect(Collectors.toList());
    }

    /** A quiz includes its correct answers, so only its owner may read it. */
    @Transactional(readOnly = true)
    public QuizResponse getQuizById(Long id, User currentUser) {
        return getOwnedQuiz(id, currentUser);
    }

    @Transactional
    public QuizResponse updateQuiz(Long id, CreateQuizRequest request, User currentUser) {
        validateQuestions(request);
        Quiz quiz = quizRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Quiz not found with id: " + id));

        if (!quiz.getCreatedBy().getId().equals(currentUser.getId())) {
            throw new UnauthorizedAccessException("You are not authorized to update this quiz");
        }

        quiz.setTitle(request.getTitle());
        quiz.setDescription(request.getDescription());

        quiz.getQuestions().clear();

        if (request.getQuestions() != null) {
            for (CreateQuestionRequest qDto : request.getQuestions()) {
                quiz.addQuestion(buildQuestion(qDto));
            }
        }

        Quiz updatedQuiz = quizRepository.save(quiz);
        return mapToQuizResponse(updatedQuiz);
    }

    /** Loads a quiz for hosting a live game. Only the owner may host it. */
    @Transactional(readOnly = true)
    public QuizResponse getOwnedQuiz(Long id, User currentUser) {
        Quiz quiz = quizRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Quiz not found with id: " + id));
        if (!quiz.getCreatedBy().getId().equals(currentUser.getId())) {
            throw new UnauthorizedAccessException("You are not authorized to host this quiz");
        }
        return mapToQuizResponse(quiz);
    }

    @Transactional
    public void deleteQuiz(Long id, User currentUser) {
        Quiz quiz = quizRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Quiz not found with id: " + id));

        if (!quiz.getCreatedBy().getId().equals(currentUser.getId())) {
            throw new UnauthorizedAccessException("You are not authorized to delete this quiz");
        }

        quizRepository.delete(quiz);
    }

    // =====================================================================
    // Public library
    // =====================================================================

    /** Owner publishes a quiz to the library, or takes it back down. */
    @Transactional
    public QuizResponse setVisibility(Long id, boolean makePublic, User currentUser) {
        Quiz quiz = quizRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Quiz not found with id: " + id));
        if (!quiz.getCreatedBy().getId().equals(currentUser.getId())) {
            throw new UnauthorizedAccessException("You are not authorized to change this quiz");
        }
        quiz.setIsPublic(makePublic);
        return mapToQuizResponse(quizRepository.save(quiz));
    }

    /**
     * Browse public quizzes (title/description search). Returns summaries only:
     * the questions, and above all the answers, are never part of a listing.
     */
    @Transactional(readOnly = true)
    public PublicQuizPage getPublicQuizzes(String search, int page, int size) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), MAX_PUBLIC_PAGE_SIZE);
        PageRequest pageable = PageRequest.of(safePage, safeSize);

        String term = search == null ? "" : search.replaceAll("[%_\\\\]", " ").trim().toLowerCase(Locale.ROOT);
        if (term.length() > MAX_SEARCH_LENGTH) {
            term = term.substring(0, MAX_SEARCH_LENGTH);
        }

        Page<Quiz> result = term.isEmpty()
                ? quizRepository.findPublic(pageable)
                : quizRepository.searchPublic("%" + term + "%", pageable);

        List<PublicQuizSummary> items = result.getContent().stream()
                .map(q -> new PublicQuizSummary(
                        q.getId(),
                        q.getTitle(),
                        q.getDescription(),
                        q.getCreatedBy() != null ? q.getCreatedBy().getUsername() : null,
                        q.getQuestions() != null ? q.getQuestions().size() : 0,
                        q.getCreatedAt()))
                .collect(Collectors.toList());
        return new PublicQuizPage(items, result.getNumber(), result.getTotalPages(), result.getTotalElements());
    }

    /**
     * Copies a public quiz (or one of your own) into your account as a private quiz you can
     * edit and host. A quiz that is neither public nor yours looks like it does not exist.
     */
    @Transactional
    public QuizResponse copyQuiz(Long id, User currentUser) {
        Quiz source = quizRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Quiz not found with id: " + id));
        boolean owner = source.getCreatedBy().getId().equals(currentUser.getId());
        if (!owner && !Boolean.TRUE.equals(source.getIsPublic())) {
            throw new ResourceNotFoundException("Quiz not found with id: " + id);
        }
        if (quizRepository.countByCreatedById(currentUser.getId()) >= MAX_QUIZZES_PER_USER) {
            throw new BadRequestException("You already have " + MAX_QUIZZES_PER_USER
                    + " quizzes. Delete one before copying another.");
        }

        String title = owner ? withCopySuffix(source.getTitle()) : source.getTitle();
        Quiz copy = Quiz.builder()
                .title(title)
                .description(source.getDescription())
                .createdBy(currentUser)
                .isPublic(false)
                .questions(new ArrayList<>())
                .build();

        for (Question original : source.getQuestions()) {
            Question question = Question.builder()
                    .questionText(original.getQuestionText())
                    .imageUrl(original.getImageUrl())
                    .type(QuestionType.orDefault(original.getType()))
                    .timeLimitSeconds(original.getTimeLimitSeconds())
                    .points(original.getPoints())
                    .options(new ArrayList<>())
                    .build();
            for (Option option : original.getOptions()) {
                question.addOption(Option.builder()
                        .optionText(option.getOptionText())
                        .isCorrect(option.getIsCorrect())
                        .build());
            }
            copy.addQuestion(question);
        }

        return mapToQuizResponse(quizRepository.save(copy));
    }

    private static String withCopySuffix(String title) {
        String suffixed = title + " (copy)";
        return suffixed.length() <= 255 ? suffixed : suffixed.substring(0, 255);
    }

    // =====================================================================
    // Building and validating questions
    // =====================================================================

    private Question buildQuestion(CreateQuestionRequest qDto) {
        QuestionType type = QuestionType.orDefault(qDto.getType());
        Question question = Question.builder()
                .questionText(qDto.getQuestionText())
                .imageUrl(qDto.getImageUrl())
                .type(type)
                .timeLimitSeconds(qDto.getTimeLimitSeconds() != null ? qDto.getTimeLimitSeconds() : 20)
                .points(qDto.getPoints() != null ? qDto.getPoints() : 1000)
                .options(new ArrayList<>())
                .build();

        if (qDto.getOptions() != null) {
            for (CreateOptionRequest oDto : qDto.getOptions()) {
                // Every stored option of a type-the-answer question is an accepted answer.
                boolean correct = type == QuestionType.TYPE_ANSWER || Boolean.TRUE.equals(oDto.getIsCorrect());
                question.addOption(Option.builder()
                        .optionText(oDto.getOptionText())
                        .isCorrect(correct)
                        .build());
            }
        }
        return question;
    }

    /** Each question type has its own rules for how many options it needs and what is correct. */
    private void validateQuestions(CreateQuizRequest request) {
        if (request.getQuestions() == null) {
            return;
        }
        int number = 0;
        for (CreateQuestionRequest q : request.getQuestions()) {
            number++;
            QuestionType type = QuestionType.orDefault(q.getType());
            List<CreateOptionRequest> options = q.getOptions();
            int size = options == null ? 0 : options.size();

            if (type == QuestionType.TYPE_ANSWER) {
                if (size < 1 || size > 6) {
                    throw new BadRequestException("Question " + number + " needs between 1 and 6 accepted answers");
                }
            } else if (type == QuestionType.TRUE_FALSE) {
                if (size != 2) {
                    throw new BadRequestException("Question " + number + " must have exactly 2 options (True and False)");
                }
                requireExactlyOneCorrect(options, number);
            } else {
                if (size < 2) {
                    throw new BadRequestException("Question " + number + " needs at least 2 options");
                }
                requireExactlyOneCorrect(options, number);
            }
        }
    }

    private void requireExactlyOneCorrect(List<CreateOptionRequest> options, int number) {
        long correct = options.stream().filter(o -> Boolean.TRUE.equals(o.getIsCorrect())).count();
        if (correct != 1) {
            throw new BadRequestException("Question " + number + " must have exactly one correct option");
        }
    }

    // =====================================================================
    // Mapping
    // =====================================================================

    public QuizResponse mapToQuizResponse(Quiz quiz) {
        List<QuestionResponse> questionResponses = quiz.getQuestions() != null
                ? quiz.getQuestions().stream().map(this::mapToQuestionResponse).collect(Collectors.toList())
                : List.of();

        return QuizResponse.builder()
                .id(quiz.getId())
                .title(quiz.getTitle())
                .description(quiz.getDescription())
                .createdById(quiz.getCreatedBy() != null ? quiz.getCreatedBy().getId() : null)
                .createdByUsername(quiz.getCreatedBy() != null ? quiz.getCreatedBy().getUsername() : null)
                .createdAt(quiz.getCreatedAt())
                .isPublic(Boolean.TRUE.equals(quiz.getIsPublic()))
                .questions(questionResponses)
                .build();
    }

    private QuestionResponse mapToQuestionResponse(Question question) {
        List<OptionResponse> optionResponses = question.getOptions() != null
                ? question.getOptions().stream().map(this::mapToOptionResponse).collect(Collectors.toList())
                : List.of();

        return QuestionResponse.builder()
                .id(question.getId())
                .questionText(question.getQuestionText())
                .imageUrl(question.getImageUrl())
                .type(QuestionType.orDefault(question.getType()))
                .timeLimitSeconds(question.getTimeLimitSeconds())
                .points(question.getPoints())
                .options(optionResponses)
                .build();
    }

    private OptionResponse mapToOptionResponse(Option option) {
        return OptionResponse.builder()
                .id(option.getId())
                .optionText(option.getOptionText())
                .isCorrect(option.getIsCorrect())
                .build();
    }
}