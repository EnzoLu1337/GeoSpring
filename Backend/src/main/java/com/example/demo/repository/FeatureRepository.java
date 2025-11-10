package com.example.demo.repository;

import com.example.demo.entity.FeatureEntity;
import org.springframework.transaction.annotation.Transactional; // Используем из Spring
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;

public interface FeatureRepository extends JpaRepository<FeatureEntity, Long> {

    /**
     * Находит все фичи, связанные с определенным загруженным файлом по ID файла.
     * @param fileId ID файла (из таблицы uploaded_files).
     * @return Список FeatureEntity.
     */
    List<FeatureEntity> findByFileId(Long fileId);

    /**
     * Находит существующие хеши данных (dataHash) среди переданного набора хешей.
     * Используется для проверки дубликатов фич при загрузке.
     * @param hashes Набор хешей для проверки.
     * @return Набор существующих в БД хешей из числа переданных.
     */
    @Query("SELECT fe.dataHash FROM FeatureEntity fe WHERE fe.dataHash IN :hashes")
    Set<String> findExistingDataHashes(@Param("hashes") Set<String> hashes);

    /**
     * Находит фичи, пересекающиеся с BBox, и возвращает только необходимые поля:
     * геометрию (как WKB), properties (как JSONB/String), ranking_score.
     * Использует нативный SQL для функций PostGIS.
     * @param minLon Минимальная долгота BBox.
     * @param minLat Минимальная широта BBox.
     * @param maxLon Максимальная долгота BBox.
     * @param maxLat Максимальная широта BBox.
     * @return Список массивов Object[], где:
     *         Object[0] = geometry (byte[] или Object, зависит от драйвера)
     *         Object[1] = properties (String или Map, зависит от драйвера/настроек JSONB)
     *         Object[2] = ranking_score (Double или null)
     */
    @Query(value = """
        SELECT
            f.geometry,        -- 0: Геометрия (обычно как WKB byte[])
            f.properties,      -- 1: Свойства (JSONB, может прийти как String или Map)
            f.ranking_score    -- 2: Рейтинг (Double или null)
        FROM
            features f
        WHERE
            f.geometry IS NOT NULL
        AND ST_Intersects(
            f.geometry,
            ST_MakeEnvelope(:minLon, :minLat, :maxLon, :maxLat, 4326) -- Убедитесь, что SRID верен
        )
        """, nativeQuery = true)
    List<Object[]> findFeaturesIntersectingProjection(
                                                       @Param("minLon") double minLon, @Param("minLat") double minLat,
                                                       @Param("maxLon") double maxLon, @Param("maxLat") double maxLat
    );

    /**
     * Рассчитывает "сырые" данные для рейтинга участков.
     * Включает: id_sub, owner_id, площадь, расстояние до ближайшего канала,
     * количество соседних участков того же владельца, кадастровый номер.
     * Использует нативный SQL для функций PostGIS и оператора <-> (KNN).
     * @param featureTypeKey Ключ свойства для типа объекта (e.g., "featureType").
     * @param plotTypeValue Значение свойства для участков (e.g., "land_plot").
     * @param channelTypeValue Значение свойства для каналов (e.g., "water_channel").
     * @param ownerKey Ключ свойства для ID владельца (e.g., "land_inn").
     * @param radiusMeters Радиус поиска соседних участков в метрах.
     * @param defaultMaxDistance Значение, возвращаемое, если канал не найден.
     * @return Список массивов Object[], каждый содержит сырые данные для одного участка.
     */
    @Query(value = """
    SELECT
        p.properties ->> 'id_sub' AS id_sub,        -- 0
        p.properties ->> :ownerKey AS owner_id,     -- 1
        COALESCE(ST_Area(p.geometry::geography), 0.0) AS area_sq_meters, -- 2
        COALESCE(nearest_channel.distance, :defaultMaxDistance) AS distance_meters, -- 3
        (SELECT COUNT(*)
         FROM features other
         WHERE other.properties ->> :featureTypeKey = :plotTypeValue
           AND other.properties ->> :ownerKey = p.properties ->> :ownerKey
           AND other.properties ->> 'id_sub' != p.properties ->> 'id_sub'
           AND ST_DWithin(p.geometry::geography, other.geometry::geography, :radiusMeters)
        ) AS nearby_owner_plots_count,             -- 4
        p.properties ->> 'cad_num' AS cad_num        -- 5
    FROM features p
    LEFT JOIN LATERAL (
        SELECT ST_Distance(p.geometry::geography, c.geometry::geography) as distance
        FROM features c
        WHERE c.properties ->> :featureTypeKey = :channelTypeValue AND c.geometry IS NOT NULL
        ORDER BY p.geometry <-> c.geometry
        LIMIT 1
    ) AS nearest_channel ON TRUE
    WHERE p.properties ->> :featureTypeKey = :plotTypeValue
      AND p.properties ->> :ownerKey IS NOT NULL
      AND p.geometry IS NOT NULL
    """, nativeQuery = true)
    List<Object[]> calculateNearestChannelPlotScores(
            @Param("featureTypeKey") String featureTypeKey,
            @Param("plotTypeValue") String plotTypeValue,
            @Param("channelTypeValue") String channelTypeValue,
            @Param("ownerKey") String ownerKey,
            @Param("radiusMeters") double radiusMeters,
            @Param("defaultMaxDistance") double defaultMaxDistance
    );

    /**
     * Находит одну FeatureEntity по значению поля 'id_sub' внутри JSONB properties.
     * Использует нативный SQL из-за оператора '->>'.
     * Требует наличия B-Tree индекса на (properties ->> 'id_sub') для производительности.
     * @param idSub Значение 'id_sub' для поиска.
     * @return Найденная FeatureEntity или null, если не найдена.
     */
    // Индекс: CREATE INDEX IF NOT EXISTS idx_features_properties_idsub_btree ON features ((properties ->> 'id_sub'));
    @Query(value = "SELECT * FROM features f WHERE f.properties ->> 'id_sub' = :idSub LIMIT 1", nativeQuery = true) // Обязательно для нативного SQL
    FeatureEntity findByIdSubProperty(@Param("idSub") String idSub);

    /**
     * Выбирает ID участка (из properties->>'id_sub') и сохраненный рейтинг (rankingScore)
     * для всех сущностей, являющихся участками и у которых рейтинг был рассчитан (не NULL).
     * Использует нативный SQL из-за оператора '->>'.
     * @param plotTypeValue Значение свойства для участков (e.g., "land_plot").
     * @param featureTypeKey Ключ свойства для типа объекта (e.g., "featureType").
     * @return Список массивов Object[], где Object[0] = id_sub (String), Object[1] = rankingScore (Double).
     */
    // Индекс на ranking_score: CREATE INDEX IF NOT EXISTS idx_features_ranking_score ON features (ranking_score);
    @Query(value = """
        SELECT
            f.properties ->> 'id_sub',
            f.ranking_score            -- Имя колонки
        FROM
            features f                 -- Имя таблицы
        WHERE
            f.properties ->> :featureTypeKey = :plotTypeValue
        AND f.ranking_score IS NOT NULL  -- Имя колонки
        """, nativeQuery = true)
    List<Object[]> findAllPlotScores(
            @Param("plotTypeValue") String plotTypeValue,
            @Param("featureTypeKey") String featureTypeKey
    );

    long countByFileId(Long fileId);

    /**
     * Сбрасывает (устанавливает в NULL) поля rankingScore и rankingCalculatedAt
     * для всех FeatureEntity, у которых тип соответствует заданным параметрам.
     * Использует нативный SQL из-за оператора '->>'.
     * @param plotTypeValue Значение свойства для участков (e.g., "land_plot").
     * @param featureTypeKey Ключ свойства для типа объекта (e.g., "featureType").
     * @return Количество обновленных записей.
     */
    @Modifying
    @Transactional
    @Query(value = "UPDATE features SET ranking_score = NULL, ranking_calculated_at = NULL WHERE properties ->> :featureTypeKey = :plotTypeValue",
            nativeQuery = true)
    int resetRankingForFeatureType(
            @Param("plotTypeValue") String plotTypeValue,
            @Param("featureTypeKey") String featureTypeKey);

}