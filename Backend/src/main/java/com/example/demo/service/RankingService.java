package com.example.demo.service;

import com.example.demo.dto.PlotRankingScore;
import com.example.demo.dto.RankingCriteria;
import com.example.demo.entity.FeatureEntity; // Импорт FeatureEntity
import com.example.demo.repository.FeatureRepository;
import jakarta.persistence.EntityManager;      // Импорт EntityManager
import jakarta.persistence.PersistenceContext; // Импорт PersistenceContext
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class RankingService {

    private static final Logger logger = LoggerFactory.getLogger(RankingService.class);
    private final FeatureRepository featureRepository;
    private static final double DEFAULT_MAX_DISTANCE = 999999999.0;
    private static final int BATCH_UPDATE_SIZE = 500;
    @PersistenceContext
    private EntityManager entityManager;

    public RankingService(FeatureRepository featureRepository) {
        this.featureRepository = featureRepository;
    }

    /**
     * Рассчитывает рейтинг для участков на основе критериев и сохраняет результат в базу данных.
     * Использует итеративный подход с пакетной записью через EntityManager для обновления сущностей.
     *
     * @param criteria Критерии ранжирования (веса, ключи свойств и т.д.).
     * @return Количество участков, для которых был успешно сохранен рейтинг.
     */
    @Transactional // Метод изменяет данные, нужна транзакция
    public int calculateAndSaveRankings(RankingCriteria criteria) {
        logger.info("Starting plot ranking calculation and saving with criteria: {}", criteria);

        // 1. Получаем "сырые" данные для расчета из репозитория
        List<Object[]> rawResults = featureRepository.calculateNearestChannelPlotScores(
                criteria.getFeatureTypePropertyKey(), criteria.getPlotFeatureTypeValue(),
                criteria.getChannelFeatureTypeValue(), criteria.getOwnerPropertyKey(),
                criteria.getClusterRadiusMeters(), DEFAULT_MAX_DISTANCE
        );

        if (rawResults == null || rawResults.isEmpty()) {
            logger.warn("No raw plot data found matching criteria for ranking calculation. No plots will be updated.");
            return 0; // Нет данных для расчета
        }

        // 2. Парсим сырые результаты в объекты DTO (PlotRankingScore)
        Map<String, PlotRankingScore> scoresMap = new HashMap<>();
        logger.debug("Parsing raw results from DB..."); // Лог начала парсинга
        for (Object[] result : rawResults) {
            if (result == null || result.length < 6) {
                logger.warn("Skipping null or incomplete raw result row.");
                continue;
            }
            try {
                String idSub = (String) result[0];
                String ownerId = (String) result[1];
                double area = (result[2] != null) ? Double.parseDouble(result[2].toString()) : 0.0;
                double distance = (result[3] != null) ? ((Number) result[3]).doubleValue() : DEFAULT_MAX_DISTANCE;
                int nearbyCount = (result[4] != null) ? ((Number) result[4]).intValue() : 0;
                String cadNum = (result[5] != null) ? (String) result[5] : null;

                if (idSub != null && !idSub.trim().isEmpty()) {
                    scoresMap.put(idSub, new PlotRankingScore(idSub, ownerId, cadNum, area, distance, nearbyCount));
                } else {
                    logger.warn("Skipping row due to null or empty id_sub in raw results: {}", Arrays.toString(result));
                }
            } catch (Exception e) {
                logger.error("Error parsing raw score data row. Data: [{}], Error: {}",
                        Arrays.toString(result), e.getMessage(), e);
            }
        }

        if (scoresMap.isEmpty()) {
            logger.warn("No plot data could be parsed successfully for ranking. No plots will be updated.");
            return 0;
        }
        logger.info("Successfully parsed {} plot scores from database results.", scoresMap.size());

        // 3. Нормализуем и рассчитываем финальный рейтинг
        List<PlotRankingScore> scoresList = new ArrayList<>(scoresMap.values());
        normalizeScores(scoresList);
        calculateFinalScores(scoresList, criteria);

        // 4. Обновляем сущности FeatureEntity в БД
        logger.info("Updating ranking scores in the database for {} plots...", scoresList.size());
        int updatedCount = 0;
        OffsetDateTime calculationTime = OffsetDateTime.now();

        // Итеративный подход с пакетной записью (Вариант 1)
        for (int i = 0; i < scoresList.size(); i++) {
            PlotRankingScore scoreDto = scoresList.get(i);
            if (scoreDto.getIdSub() == null) {
                logger.warn("Skipping score DTO with null id_sub at index {}", i);
                continue;
            }

            FeatureEntity entity = featureRepository.findByIdSubProperty(scoreDto.getIdSub());

            if (entity != null) {
                entity.setRankingScore(scoreDto.getFinalScore());
                entity.setRankingCalculatedAt(calculationTime);
                updatedCount++;
                // Периодически сбрасываем изменения и очищаем кэш
                if (updatedCount > 0 && updatedCount % BATCH_UPDATE_SIZE == 0) {
                    logger.debug("Flushing and clearing EntityManager at {} updates.", updatedCount);
                    entityManager.flush();
                    entityManager.clear();
                }
            } else {
                logger.warn("FeatureEntity not found for id_sub: '{}' during update. Score data: {}",
                        scoreDto.getIdSub(), scoreDto);
            }
        }
        // Финальный flush и clear для оставшихся изменений
        entityManager.flush();
        entityManager.clear();

        logger.info("Ranking calculation and saving complete. Successfully updated {} plots in the database.", updatedCount);
        return updatedCount;
    }

    // Метод для нормализации "сырых" значений рейтинга [0, 1]
    private void normalizeScores(List<PlotRankingScore> scores) {
        if (scores == null || scores.isEmpty()) return;

        if (scores.size() == 1) {
            PlotRankingScore singleScore = scores.get(0);
            singleScore.setScoreArea(1.0);
            singleScore.setScoreDistance(singleScore.getRawDistance() >= DEFAULT_MAX_DISTANCE ? 0.0 : 1.0);
            singleScore.setScoreCluster(1.0);
            logger.debug("Normalizing single plot.");
            return;
        }

        double minArea = scores.stream().mapToDouble(PlotRankingScore::getRawArea).min().orElse(0);
        double maxArea = scores.stream().mapToDouble(PlotRankingScore::getRawArea).max().orElse(0);
        double minDistance = scores.stream().mapToDouble(PlotRankingScore::getRawDistance).min().orElse(0);
        double maxDistance = scores.stream()
                .mapToDouble(PlotRankingScore::getRawDistance)
                .filter(d -> d < DEFAULT_MAX_DISTANCE)
                .max()
                .orElse(minDistance);
        if (minDistance >= DEFAULT_MAX_DISTANCE) maxDistance = minDistance;

        int minCount = scores.stream().mapToInt(PlotRankingScore::getRawNearbyCount).min().orElse(0);
        int maxCount = scores.stream().mapToInt(PlotRankingScore::getRawNearbyCount).max().orElse(0);

        double deltaArea = (maxArea > minArea) ? (maxArea - minArea) : 1.0;
        double deltaDistance = (maxDistance > minDistance) ? (maxDistance - minDistance) : 1.0;
        double deltaCount = (maxCount > minCount) ? (double)(maxCount - minCount) : 1.0;

        logger.debug("Normalization Ranges: Area[{}, {}], Dist[{}, {}], Count[{}, {}]",
                minArea, maxArea, minDistance, maxDistance, minCount, maxCount);
        logger.debug("Normalization Deltas: Area: {}, Dist: {}, Count: {}", deltaArea, deltaDistance, deltaCount);

        for (PlotRankingScore score : scores) {
            double normArea = (deltaArea != 1.0 || maxArea != minArea) ? (score.getRawArea() - minArea) / deltaArea : (maxArea > 0 ? 1.0 : 0.0);
            double normDist;
            if (score.getRawDistance() >= DEFAULT_MAX_DISTANCE || (deltaDistance == 1.0 && maxDistance == minDistance)) normDist = 0.0;
            else if (deltaDistance != 1.0) normDist = 1.0 - (score.getRawDistance() - minDistance) / deltaDistance;
            else normDist = 1.0; // All real distances are the same
            double normCluster = (deltaCount != 1.0 || maxCount != minCount) ? (double)(score.getRawNearbyCount() - minCount) / deltaCount : (maxCount > 0 ? 1.0 : 0.0);

            score.setScoreArea(Math.max(0.0, Math.min(1.0, normArea)));
            score.setScoreDistance(Math.max(0.0, Math.min(1.0, normDist)));
            score.setScoreCluster(Math.max(0.0, Math.min(1.0, normCluster)));
        }
    }

    // Метод для расчета финального взвешенного рейтинга
    private void calculateFinalScores(List<PlotRankingScore> scores, RankingCriteria criteria) {
        logger.info("Calculating final scores using weights: Area={}, Distance={}, Cluster={}",
                criteria.getWeightArea(), criteria.getWeightDistance(), criteria.getWeightCluster());

        if (Math.abs(criteria.getWeightArea() + criteria.getWeightDistance() + criteria.getWeightCluster()) < 1e-6) {
            logger.warn("Sum of weights is close to zero! Final scores will likely be zero.");
        }

        for (PlotRankingScore score : scores) {
            double finalScoreValue = (score.getScoreArea() * criteria.getWeightArea())
                    + (score.getScoreDistance() * criteria.getWeightDistance())
                    + (score.getScoreCluster() * criteria.getWeightCluster());
            score.setFinalScore(finalScoreValue);
        }
        // Логгирование примера итоговых скоров (опционально)
        // logger.debug("Example final scores (first 5): {}", scores.stream().limit(5)...);
    }

    /**
     * Сбрасывает (устанавливает в NULL) сохраненный рейтинг для участков,
     * определенных переданными критериями.
     * @param criteria Критерии для определения типа объекта "участок".
     * @return Количество обновленных (сброшенных) записей.
     */
    @Transactional
    public int resetAllPlotRankings(RankingCriteria criteria) {
        logger.warn("Resetting ranking score for plot features defined by criteria: {}", criteria);
        return featureRepository.resetRankingForFeatureType(
                criteria.getPlotFeatureTypeValue(),
                criteria.getFeatureTypePropertyKey()
        );
    }
}