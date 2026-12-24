package com.techpulse.ingestion.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.techpulse.ingestion.model.Article;

@Repository
public interface ArticleRepository extends JpaRepository<Article, Integer> {

    List<Article> findByCategoryId(int categoryId);

    List<Article> findByStatus(String status);

    boolean existsByUrl(String url);

    boolean existsByUrlHash(String urlHash);

    long countByStatus(String status);
}
