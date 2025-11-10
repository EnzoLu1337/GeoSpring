package com.example.demo.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.locationtech.jts.geom.Geometry;

import java.time.OffsetDateTime; // Используем OffsetDateTime для учета часового пояса
import java.util.Map;

@Entity
@Table(name = "features", indexes = {
        @Index(name = "idx_features_data_hash", columnList = "dataHash", unique = true)
        // Опционально: Индекс на ranking_score для быстрой сортировки/фильтрации по рейтингу
        // @Index(name = "idx_features_ranking_score", columnList = "rankingScore")
})
public class FeatureEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(columnDefinition = "geometry(Geometry, 4326)")
    private Geometry geometry;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private Map<String, Object> properties;

    @Column(unique = true, nullable = false)
    private String dataHash;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "file_id", nullable = false)
    private FileEntity file;

    @Column(name = "ranking_score") // Имя колонки в БД
    private Double rankingScore; // Может быть null, если рейтинг не считался

    @Column(name = "ranking_calculated_at")
    private OffsetDateTime rankingCalculatedAt; // Время последнего расчета

    public Double getRankingScore() { return rankingScore; }
    public void setRankingScore(Double rankingScore) { this.rankingScore = rankingScore; }
    public OffsetDateTime getRankingCalculatedAt() { return rankingCalculatedAt; }
    public void setRankingCalculatedAt(OffsetDateTime rankingCalculatedAt) { this.rankingCalculatedAt = rankingCalculatedAt; }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Geometry getGeometry() { return geometry; }
    public void setGeometry(Geometry geometry) { this.geometry = geometry; }
    public Map<String, Object> getProperties() { return properties; }
    public void setProperties(Map<String, Object> properties) { this.properties = properties; }
    public String getDataHash() { return dataHash; }
    public void setDataHash(String dataHash) { this.dataHash = dataHash; }
    public FileEntity getFile() { return file; }
    public void setFile(FileEntity file) { this.file = file; }
}