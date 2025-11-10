package com.example.demo.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

public class GeoJsonFeatureCollection {
    @JsonProperty("type")
    private final String type = "FeatureCollection";

    @JsonProperty("features")
    private List<GeoJsonFeature> features;

    public String getType() {
        return type;
    }

    public List<GeoJsonFeature> getFeatures() {
        return features;
    }

    public void setFeatures(List<GeoJsonFeature> features) {
        this.features = features;
    }
}