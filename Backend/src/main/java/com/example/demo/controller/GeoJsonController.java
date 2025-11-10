package com.example.demo.controller;

import com.example.demo.dto.GeoJsonFeature;
import com.example.demo.dto.GeoJsonFeatureCollection;
import com.example.demo.repository.FeatureRepository; // Репозиторий для доступа к данным
import com.fasterxml.jackson.core.type.TypeReference; // Для парсинга Map из JSON
import com.fasterxml.jackson.databind.ObjectMapper; // Для работы с JSON (парсинг properties)
// --- JTS Imports ---
import org.locationtech.jts.geom.Geometry; // Нужный нам тип геометрии (JTS)
// --- GeoLatte Imports ---
import org.geolatte.geom.jts.JTS; // Конвертер между GeoLatte и JTS
// Убираем WKBReader, т.к. геометрия приходит как объект GeoLatte
// import org.locationtech.jts.io.ParseException;
// import org.locationtech.jts.io.WKBReader;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired; // Можно использовать Autowired или конструктор
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException; // Для исключений ObjectMapper
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api")
@CrossOrigin(origins = "*")
public class GeoJsonController {

    private static final Logger logger = LoggerFactory.getLogger(GeoJsonController.class);

    private final FeatureRepository featureRepository;
    private final ObjectMapper objectMapper;

    @Autowired
    public GeoJsonController(FeatureRepository featureRepository, ObjectMapper objectMapper) {
        this.featureRepository = featureRepository;
        this.objectMapper = objectMapper;
    }

    /**
     * Получает фичи (как проекцию), пересекающиеся с заданным Bounding Box (BBox),
     * и возвращает их как GeoJSON FeatureCollection.
     * Включает сохраненный рейтинг в свойства фич.
     * @param minLon Минимальная долгота BBox.
     * @param minLat Минимальная широта BBox.
     * @param maxLon Максимальная долгота BBox.
     * @param maxLat Максимальная широта BBox.
     * @return ResponseEntity с GeoJsonFeatureCollection или ошибкой.
     */
    @GetMapping(value = "/geojson/bbox", produces = "application/geo+json")
    public ResponseEntity<?> getGeoJsonByBbox(
            @RequestParam double minLon, @RequestParam double minLat,
            @RequestParam double maxLon, @RequestParam double maxLat) { // Исправлено @Param на @RequestParam
        logger.info("Request received for /api/geojson/bbox with bounds: minLon={}, minLat={}, maxLon={}, maxLat={}",
                minLon, minLat, maxLon, maxLat);

        // Валидация входных координат
        if (minLon > maxLon || minLat > maxLat) {
            logger.warn("Invalid bounding box coordinates: min > max.");
            return ResponseEntity.badRequest().body(Map.of("error", "Некорректные координаты BBox: minLon/minLat > maxLon/maxLat."));
        }
        if (minLon < -180 || maxLon > 180 || minLat < -90 || maxLat > 90) {
            logger.warn("Bounding box coordinates out of valid range [-180/180, -90/90].");
            return ResponseEntity.badRequest().body(Map.of("error", "Координаты BBox выходят за допустимые пределы."));
        }

        try {
            // Вызываем метод репозитория, возвращающий проекцию (Object[])
            List<Object[]> results = featureRepository.findFeaturesIntersectingProjection(minLon, minLat, maxLon, maxLat);
            logger.info("Found {} features intersecting the bounding box (projection).", results.size());
            // Конвертируем результат в GeoJSON
            return ResponseEntity.ok(objectArrayToFeatureCollection(results));
        } catch (Exception e) {
            logger.error("Error fetching features projection by BBox", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("error", "Ошибка при получении гео-объектов по BBox: " + e.getMessage()));
        }
    }

    /**
     * Вспомогательный метод для конвертации списка массивов Object[] (проекции)
     * в GeoJsonFeatureCollection. Ожидаемый порядок в Object[]:
     * 0: Геометрия (как org.geolatte.geom.Geometry или совместимый тип)
     * 1: Свойства (как Map или JSON String)
     * 2: Рейтинг (как Number или null)
     * @param results Список массивов Object[], полученных из репозитория.
     * @return Объект GeoJsonFeatureCollection.
     */
    private GeoJsonFeatureCollection objectArrayToFeatureCollection(List<Object[]> results) {
        if (results == null || results.isEmpty()) {
            return createEmptyFeatureCollection(); // Возвращаем пустую коллекцию
        }

        List<GeoJsonFeature> features = results.stream()
                .filter(row -> row != null && row.length >= 2) // Базовая проверка на наличие геометрии и свойств
                .map(row -> {
                    GeoJsonFeature feature = new GeoJsonFeature();
                    Geometry jtsGeometry = null; // Для JTS геометрии
                    Map<String, Object> properties = new HashMap<>(); // Для свойств

                    // 1. Обработка Геометрии (индекс 0)
                    if (row[0] != null) {
                        try {
                            // Проверяем, является ли объект геометрией GeoLatte
                            if (row[0] instanceof org.geolatte.geom.Geometry) {
                                org.geolatte.geom.Geometry<?> geolatteGeom = (org.geolatte.geom.Geometry<?>) row[0];
                                // Конвертируем GeoLatte Geometry в JTS Geometry
                                jtsGeometry = JTS.to(geolatteGeom);
                            } else {
                                // Логгируем, если пришел неожиданный тип
                                logger.warn("Unexpected geometry type received from projection: {}", row[0].getClass().getName());
                            }
                        } catch (Exception e) {
                            // Логгируем ошибку конвертации/обработки геометрии
                            logger.error("Failed to convert or process geometry object: {}", row[0], e);
                        }
                    }
                    feature.setGeometry(jtsGeometry); // Устанавливаем JTS геометрию (может быть null)

                    // 2. Обработка Свойств (индекс 1)
                    if (row[1] != null) {
                        if (row[1] instanceof Map) {
                            // Если драйвер/Hibernate вернул уже готовую Map
                            try {
                                @SuppressWarnings("unchecked") // Подавление для каста
                                Map<String, Object> propsMap = (Map<String, Object>) row[1];
                                properties.putAll(propsMap);
                            } catch (ClassCastException cce) {
                                logger.error("Failed to cast properties column to Map: {}", row[1].getClass().getName(), cce);
                            }
                        } else if (row[1] instanceof String) {
                            // Если свойства пришли как JSON строка
                            try {
                                // Парсим JSON строку в Map
                                Map<String, Object> propsMap = objectMapper.readValue((String)row[1], new TypeReference<Map<String, Object>>() {});
                                properties.putAll(propsMap);
                            } catch (IOException e) {
                                logger.error("Failed to parse properties JSON string: {}", (String)row[1], e);
                            }
                        } else {
                            // Если пришел неожиданный тип для свойств
                            logger.warn("Unexpected type for properties column: {}", row[1].getClass().getName());
                        }
                    }

                    // 3. Обработка Рейтинга (индекс 2)
                    if (row.length > 2 && row[2] != null) {
                        if (row[2] instanceof Number) {
                            // Добавляем рейтинг в карту свойств
                            properties.put("ranking_score", ((Number) row[2]).doubleValue());
                        } else {
                            // Логгируем, если рейтинг пришел в неожиданном типе
                            logger.warn("Unexpected type for ranking_score column: {}", row[2].getClass().getName());
                        }
                    }

                    // Устанавливаем карту свойств для GeoJSON фичи
                    feature.setProperties(properties);
                    return feature; // Возвращаем собранную фичу
                })
                .collect(Collectors.toList()); // Собираем все фичи в список

        // Создаем и возвращаем итоговую коллекцию
        GeoJsonFeatureCollection collection = new GeoJsonFeatureCollection();
        collection.setFeatures(features);
        return collection;
    }

    /**
     * Вспомогательный метод для создания пустой GeoJsonFeatureCollection.
     * @return Пустой объект GeoJsonFeatureCollection.
     */
    private GeoJsonFeatureCollection createEmptyFeatureCollection() {
        GeoJsonFeatureCollection collection = new GeoJsonFeatureCollection();
        collection.setFeatures(Collections.emptyList());
        return collection;
    }

}