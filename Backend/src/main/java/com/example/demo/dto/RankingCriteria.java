package com.example.demo.dto;

public class RankingCriteria {
    // Веса
    private double weightArea = 0.4;
    private double weightDistance = 0.4;
    private double weightCluster = 0.2;

    // Ключ свойства, определяющий тип объекта (ОБЩИЙ)
    private String featureTypePropertyKey = "featureType";

    // Значение свойства для ЗЕМЕЛЬНЫХ УЧАСТКОВ
    private String plotFeatureTypeValue = "land_plot";

    // Значение свойства для ВОДНЫХ КАНАЛОВ
    private String channelFeatureTypeValue = "water_channel";

    // Ключ свойства для идентификации владельца/пользователя (ИНН)
    private String ownerPropertyKey = "land_inn";

    // Радиус поиска соседних участков владельца
    private double clusterRadiusMeters = 500.0;

    // --- Геттеры и Сеттеры ---
    public double getWeightArea() { return weightArea; }
    public void setWeightArea(double weightArea) { this.weightArea = weightArea; }
    public double getWeightDistance() { return weightDistance; }
    public void setWeightDistance(double weightDistance) { this.weightDistance = weightDistance; }
    public double getWeightCluster() { return weightCluster; }
    public void setWeightCluster(double weightCluster) { this.weightCluster = weightCluster; }
    public String getFeatureTypePropertyKey() { return featureTypePropertyKey; }
    public void setFeatureTypePropertyKey(String featureTypePropertyKey) { this.featureTypePropertyKey = featureTypePropertyKey; }
    public String getPlotFeatureTypeValue() { return plotFeatureTypeValue; }
    public void setPlotFeatureTypeValue(String plotFeatureTypeValue) { this.plotFeatureTypeValue = plotFeatureTypeValue; }
    public String getChannelFeatureTypeValue() { return channelFeatureTypeValue; }
    public void setChannelFeatureTypeValue(String channelFeatureTypeValue) { this.channelFeatureTypeValue = channelFeatureTypeValue; }
    public String getOwnerPropertyKey() { return ownerPropertyKey; }
    public void setOwnerPropertyKey(String ownerPropertyKey) { this.ownerPropertyKey = ownerPropertyKey; }
    public double getClusterRadiusMeters() { return clusterRadiusMeters; }
    public void setClusterRadiusMeters(double clusterRadiusMeters) { this.clusterRadiusMeters = clusterRadiusMeters; }

    @Override // Для логгирования
    public String toString() {
        return "RankingCriteria{" +
                "weightArea=" + weightArea +
                ", weightDistance=" + weightDistance +
                ", weightCluster=" + weightCluster +
                ", featureTypePropertyKey='" + featureTypePropertyKey + '\'' +
                ", plotFeatureTypeValue='" + plotFeatureTypeValue + '\'' +
                ", channelFeatureTypeValue='" + channelFeatureTypeValue + '\'' +
                ", ownerPropertyKey='" + ownerPropertyKey + '\'' +
                ", clusterRadiusMeters=" + clusterRadiusMeters +
                '}';
    }
}