package com.tarif.search.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Projection légère de tariff_position pour la cascade IA multi-zones,
 * sans chargement du champ JSONB regulatory_data.
 */
@Entity
@Table(name = "tariff_position")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class TariffPosition {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "zone_code", nullable = false, length = 8)
    private String zoneCode = "DZ";

    @Column(nullable = false, length = 16)
    private String code = "";

    @Column(name = "chapter_code", nullable = false, length = 4)
    private String chapterCode = "";

    @Column(name = "pos4_code", nullable = false, length = 4)
    private String pos4Code = "";

    @Column(name = "hs6_code", nullable = false, length = 6)
    private String hs6Code = "";

    @Column(nullable = false, length = 4096)
    private String description;

    @Column(name = "dash_level", nullable = false)
    private Integer dashLevel = 0;

    @Column(name = "is_title", nullable = false)
    private Boolean isTitle = false;

    @Column(name = "row_order", nullable = false)
    private Integer rowOrder = 0;

    public TariffPosition(
            Long id,
            String zoneCode,
            String code,
            String pos4Code,
            String hs6Code,
            String description,
            Integer dashLevel,
            Boolean isTitle,
            Integer rowOrder) {
        this.id = id;
        this.zoneCode = zoneCode != null ? zoneCode : "DZ";
        this.code = code != null ? code : "";
        this.pos4Code = pos4Code != null ? pos4Code : "";
        this.chapterCode = this.pos4Code.length() >= 2 ? this.pos4Code.substring(0, 2) : "";
        this.hs6Code = hs6Code != null ? hs6Code : "";
        this.description = description;
        this.dashLevel = dashLevel != null ? dashLevel : 0;
        this.isTitle = isTitle != null ? isTitle : false;
        this.rowOrder = rowOrder != null ? rowOrder : 0;
    }
}
