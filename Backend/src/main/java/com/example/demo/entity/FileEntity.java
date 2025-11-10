package com.example.demo.entity;

import jakarta.persistence.*;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "uploaded_files", indexes = {
        @Index(name = "idx_uploaded_files_zip_hash", columnList = "zipHash", unique = true),
        @Index(name = "idx_uploaded_files_content_hash", columnList = "contentHash")
})
public class FileEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String fileName;

    @Column(nullable = false)
    private LocalDateTime uploadDate;

    @Column(unique = true, nullable = false) // Хеш самого загруженного ZIP-файла
    private String zipHash;

    @Column(nullable = true) // Хеш содержимого (GeoJSON), может быть null до обработки
    private String contentHash; // Не делаем unique, т.к. один и тот же контент может быть загружен разными файлами

    @OneToMany(mappedBy = "file", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    private List<FeatureEntity> features = new ArrayList<>();

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getFileName() {
        return fileName;
    }

    public void setFileName(String fileName) {
        this.fileName = fileName;
    }

    public LocalDateTime getUploadDate() {
        return uploadDate;
    }

    public void setUploadDate(LocalDateTime uploadDate) {
        this.uploadDate = uploadDate;
    }

    public String getZipHash() {
        return zipHash;
    }

    public void setZipHash(String zipHash) {
        this.zipHash = zipHash;
    }

    public String getContentHash() {
        return contentHash;
    }

    public void setContentHash(String contentHash) {
        this.contentHash = contentHash;
    }

    public List<FeatureEntity> getFeatures() {
        return features;
    }

    public void setFeatures(List<FeatureEntity> features) {
        this.features = features;
    }
}