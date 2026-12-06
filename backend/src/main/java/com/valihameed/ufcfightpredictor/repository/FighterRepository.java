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
    long countByCategoryIgnoreCase(String category);
    long countByCategoryIgnoreCaseAndPhotoUrlIsNotNull(String category);

    @Query("""
            SELECT f FROM Fighter f
            WHERE f.isChampion = true
               OR f.isInterimChampion = true
               OR f.rankedDivision IS NOT NULL
               OR f.divisionRank IS NOT NULL
               OR f.p4pRank IS NOT NULL
            """)
    List<Fighter> findAllRankedOrChampion();

    @Query("""
            SELECT f FROM Fighter f
            WHERE (
                    :normQ IS NULL OR :normQ = ''
                    OR LOWER(f.normalizedName) LIKE CONCAT('%', :normQ, '%')
                    OR REPLACE(LOWER(f.normalizedName), ' ', '') LIKE CONCAT('%', :compactQ, '%')
                    OR LOWER(f.name) LIKE LOWER(CONCAT('%', :rawQ, '%'))
                    OR LOWER(COALESCE(f.nickname, '')) LIKE LOWER(CONCAT('%', :rawQ, '%'))
                    OR LOWER(COALESCE(f.nickname, '')) LIKE CONCAT('%', :normQ, '%')
                    OR LOWER(COALESCE(f.teamName, '')) LIKE LOWER(CONCAT('%', :rawQ, '%'))
                  )
              AND (:category IS NULL OR :category = '' OR LOWER(COALESCE(f.category, '')) = LOWER(:category))
              AND (:activeOnly IS NULL OR :activeOnly = false OR f.active = true)
              AND (:championsOnly IS NULL OR :championsOnly = false OR f.isChampion = true OR f.isInterimChampion = true)
              AND (:rankedOnly IS NULL OR :rankedOnly = false OR f.isChampion = true OR f.isInterimChampion = true OR f.divisionRank IS NOT NULL OR f.p4pRank IS NOT NULL)
            ORDER BY
              CASE WHEN f.isChampion = true AND (:category IS NULL OR :category = '' OR LOWER(COALESCE(f.championDivision, f.rankedDivision, f.category, '')) = LOWER(:category)) THEN 0
                   WHEN f.isInterimChampion = true AND (:category IS NULL OR :category = '' OR LOWER(COALESCE(f.championDivision, f.rankedDivision, f.category, '')) = LOWER(:category)) THEN 1
                   WHEN f.divisionRank IS NOT NULL AND (:category IS NULL OR :category = '' OR LOWER(COALESCE(f.rankedDivision, f.category, '')) = LOWER(:category)) THEN 2
                   WHEN f.isChampion = true OR f.isInterimChampion = true OR f.divisionRank IS NOT NULL THEN 3
                   ELSE 4 END,
              COALESCE(f.divisionRank, 999) ASC,
              COALESCE(f.p4pRank, 999) ASC,
              CASE WHEN f.photoUrl IS NOT NULL THEN 0 ELSE 1 END,
              f.name ASC
            """)
    Page<Fighter> searchFighters(
            @Param("rawQ") String rawQ,
            @Param("normQ") String normQ,
            @Param("compactQ") String compactQ,
            @Param("category") String category,
            @Param("activeOnly") Boolean activeOnly,
            @Param("championsOnly") Boolean championsOnly,
            @Param("rankedOnly") Boolean rankedOnly,
            Pageable pageable);

    @Query("""
            SELECT f FROM Fighter f
            WHERE (:category IS NULL OR :category = '' OR LOWER(COALESCE(f.category, '')) = LOWER(:category))
              AND (:activeOnly IS NULL OR :activeOnly = false OR f.active = true)
              AND (:championsOnly IS NULL OR :championsOnly = false OR f.isChampion = true OR f.isInterimChampion = true)
              AND (:rankedOnly IS NULL OR :rankedOnly = false OR f.isChampion = true OR f.isInterimChampion = true OR f.divisionRank IS NOT NULL OR f.p4pRank IS NOT NULL)
            ORDER BY
              CASE WHEN f.isChampion = true AND (:category IS NULL OR :category = '' OR LOWER(COALESCE(f.championDivision, f.rankedDivision, f.category, '')) = LOWER(:category)) THEN 0
                   WHEN f.isInterimChampion = true AND (:category IS NULL OR :category = '' OR LOWER(COALESCE(f.championDivision, f.rankedDivision, f.category, '')) = LOWER(:category)) THEN 1
                   WHEN f.divisionRank IS NOT NULL AND (:category IS NULL OR :category = '' OR LOWER(COALESCE(f.rankedDivision, f.category, '')) = LOWER(:category)) THEN 2
                   WHEN f.isChampion = true OR f.isInterimChampion = true OR f.divisionRank IS NOT NULL THEN 3
                   ELSE 4 END,
              COALESCE(f.divisionRank, 999) ASC,
              CASE WHEN f.photoUrl IS NOT NULL THEN 0 ELSE 1 END,
              f.name ASC
            """)
    List<Fighter> findByDirectoryFilters(
            @Param("category") String category,
            @Param("activeOnly") Boolean activeOnly,
            @Param("championsOnly") Boolean championsOnly,
            @Param("rankedOnly") Boolean rankedOnly);

    @Query("SELECT DISTINCT f.category FROM Fighter f WHERE f.category IS NOT NULL AND f.category <> '' ORDER BY f.category ASC")
    List<String> findDistinctCategories();
}
