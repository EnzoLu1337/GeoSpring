package com.example.demo.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.locationtech.jts.geom.Geometry;

import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public class GeoJsonFeature {
    @JsonProperty("type")
    private final String type = "Feature";

    @JsonProperty("geometry")
    private Geometry geometry;

    @JsonProperty("properties")
    private Map<String, Object> properties;

    public String getType() {
        return type;
    }

    public Geometry getGeometry() {
        return geometry;
    }

    public void setGeometry(Geometry geometry) {
        this.geometry = geometry;
    }

    public Map<String, Object> getProperties() {
        return properties;
    }

    public void setProperties(Map<String, Object> properties) {
        this.properties = properties;
    }
}