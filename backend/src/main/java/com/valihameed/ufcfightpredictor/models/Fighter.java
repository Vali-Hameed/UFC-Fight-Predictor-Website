package com.valihameed.ufcfightpredictor.models;

import jakarta.persistence.*;
import lombok.*;

import java.time.OffsetDateTime;

@Entity
@Table(name = "fighters", indexes = {
        @Index(name = "idx_fighter_slug", columnList = "slug", unique = true),
        @Index(name = "idx_fighter_normalized_name", columnList = "normalized_name"),
        @Index(name = "idx_fighter_api_sports_id", columnList = "api_sports_id"),
        @Index(name = "idx_fighter_category", columnList = "category")
})
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Fighter {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "api_sports_id")
    private Long apiSportsId;

    @Column(nullable = false)
    private String name;

    @Column(name = "normalized_name", nullable = false)
    private String normalizedName;

    @Column(nullable = false, unique = true)
    private String slug;

    private String nickname;

    @Column(name = "photo_url")
    private String photoUrl;

    private String height;

    private String weight;

    private String reach;

    private String stance;

    private String category;

    @Column(name = "team_name")
    private String teamName;

    private String gender;

    private Boolean active;

    @Column(name = "is_champion")
    private Boolean isChampion;

    @Column(name = "is_interim_champion")
    private Boolean isInterimChampion;

    @Column(name = "champion_division")
    private String championDivision;

    @Column(name = "ranked_division")
    private String rankedDivision;

    @Column(name = "division_rank")
    private Integer divisionRank;

    @Column(name = "division_rank_tied")
    private Boolean divisionRankTied;

    @Column(name = "p4p_rank")
    private Integer p4pRank;

    @Column(name = "updated_at")
    private OffsetDateTime updatedAt;

    // --- Future-ready nullable career stats (for later striking/grappling enrichment) ---
    private String dob;
    private Double slpm;
    @Column(name = "str_acc")
    private Double strAcc;
    private Double sapm;
    @Column(name = "str_def")
    private Double strDef;
    @Column(name = "td_avg")
    private Double tdAvg;
    @Column(name = "td_acc")
    private Double tdAcc;
    @Column(name = "td_def")
    private Double tdDef;
    @Column(name = "sub_avg")
    private Double subAvg;
}
