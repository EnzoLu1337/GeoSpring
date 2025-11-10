package com.example.demo.configuration;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.module.SimpleModule;
import org.geotools.geojson.geom.GeometryJSON;
import org.locationtech.jts.geom.Geometry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.io.StringWriter;

@Configuration
public class JacksonConfig {

    @Bean
    public com.fasterxml.jackson.databind.Module jtsModule() {
        SimpleModule module = new SimpleModule();
        module.addSerializer(Geometry.class, new GeometrySerializer());
        return module;
    }

    public static class GeometrySerializer extends JsonSerializer<Geometry> {
        private final GeometryJSON geometryJSON = new GeometryJSON();

        @Override
        public void serialize(Geometry value,
                              JsonGenerator gen,
                              SerializerProvider serializers) throws IOException {
            try (StringWriter writer = new StringWriter()) {
                geometryJSON.write(value, writer);
                gen.writeRawValue(writer.toString());
            }
        }
    }
}