package com.example.demo.dto;

import com.fasterxml.jackson.annotation.JsonProperty; // Убедитесь, что импорт есть

public class PlotRankingScore {

    @JsonProperty("id_sub") // Имя для JSON
    private String idSub;   // Имя поля в Java (String)

    private String ownerId;
    private String cadNum;

    // Сырые значения
    private double rawArea;
    private double rawDistance;
    private int rawNearbyCount;

    // Нормализованные значения (0-1)
    private double scoreArea;
    private double scoreDistance;
    private double scoreCluster;

    // Финальный взвешенный рейтинг
    private double finalScore;

    // Конструктор принимает String idSub
    public PlotRankingScore(String idSub, String ownerId, String cadNum, double rawArea, double rawDistance, int rawNearbyCount) {
        this.idSub = idSub;
        this.ownerId = ownerId;
        this.cadNum = cadNum;
        this.rawArea = rawArea;
        this.rawDistance = rawDistance;
        this.rawNearbyCount = rawNearbyCount;
    }

    // Геттер/Сеттер для idSub
    public String getIdSub() { return idSub; }
    public void setIdSub(String idSub) { this.idSub = idSub; }

    // Остальные геттеры/сеттеры
    public String getOwnerId() { return ownerId; }
    public void setOwnerId(String ownerId) { this.ownerId = ownerId; }
    public String getCadNum() { return cadNum; }
    public void setCadNum(String cadNum) { this.cadNum = cadNum; }
    public double getRawArea() { return rawArea; }
    public void setRawArea(double rawArea) { this.rawArea = rawArea; }
    public double getRawDistance() { return rawDistance; }
    public void setRawDistance(double rawDistance) { this.rawDistance = rawDistance; }
    public int getRawNearbyCount() { return rawNearbyCount; }
    public void setRawNearbyCount(int rawNearbyCount) { this.rawNearbyCount = rawNearbyCount; }
    public double getScoreArea() { return scoreArea; }
    public void setScoreArea(double scoreArea) { this.scoreArea = scoreArea; }
    public double getScoreDistance() { return scoreDistance; }
    public void setScoreDistance(double scoreDistance) { this.scoreDistance = scoreDistance; }
    public double getScoreCluster() { return scoreCluster; }
    public void setScoreCluster(double scoreCluster) { this.scoreCluster = scoreCluster; }
    public double getFinalScore() { return finalScore; }
    public void setFinalScore(double finalScore) { this.finalScore = finalScore; }
}