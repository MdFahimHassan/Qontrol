package com.quizapp.repository;

import com.quizapp.entity.Quiz;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface QuizRepository extends JpaRepository<Quiz, Long> {
    List<Quiz> findByCreatedById(Long userId);

    long countByCreatedById(Long userId);

    /** Newest public quizzes first. */
    @EntityGraph(attributePaths = "createdBy")
    @Query("select q from Quiz q where q.isPublic = true order by q.createdAt desc, q.id desc")
    Page<Quiz> findPublic(Pageable pageable);

    /** `pattern` must already be lower-case and wrapped in % wildcards. */
    @EntityGraph(attributePaths = "createdBy")
    @Query("select q from Quiz q where q.isPublic = true "
            + "and (lower(q.title) like :pattern or lower(q.description) like :pattern) "
            + "order by q.createdAt desc, q.id desc")
    Page<Quiz> searchPublic(@Param("pattern") String pattern, Pageable pageable);
}