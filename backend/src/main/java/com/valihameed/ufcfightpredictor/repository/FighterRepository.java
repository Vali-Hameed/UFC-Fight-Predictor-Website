package com.valihameed.ufcfightpredictor.repository;

import com.valihameed.ufcfightpredictor.models.Fighter;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface FighterRepository extends JpaRepository<Fighter, Long> {
    Optional<Fighter> findBySlug(String slug);
    Optional<Fighter> findByApiSportsId(Long apiSportsId);
    Optional<Fighter> findByNormalizedName(String normalizedName);
    Optional<Fighter> findByNameIgnoreCase(String name);
    List<Fighter> findByPhotoUrlIsNotNull();

    @Query("""
            SELECT f FROM Fighter f
            WHERE (:q IS NULL OR :q = '' OR LOWER(f.name) LIKE LOWER(CONCAT('%', :q, '%')) OR LOWER(COALESCE(f.nickname, '')) LIKE LOWER(CONCAT('%', :q, '%')))
              AND (:category IS NULL OR :category = '' OR LOWER(COALESCE(f.category, '')) = LOWER(:category))
              AND (:activeOnly IS NULL OR :activeOnly = false OR f.active = true)
            ORDER BY CASE WHEN f.photoUrl IS NOT NULL THEN 0 ELSE 1 END, f.name ASC
            """)
    Page<Fighter> searchFighters(
            @Param("q") String q,
            @Param("category") String category,
            @Param("activeOnly") Boolean activeOnly,
            Pageable pageable);

    @Query("SELECT DISTINCT f.category FROM Fighter f WHERE f.category IS NOT NULL AND f.category <> '' ORDER BY f.category ASC")
    List<String> findDistinctCategories();
}
