package com.example.demo.controller;

import com.example.demo.dto.PlotRankingScore;
import com.example.demo.dto.RankingCriteria;
import com.example.demo.repository.FeatureRepository;
import com.example.demo.service.RankingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/ranking")
@CrossOrigin(origins = "*")
public class RankingController {

    private final RankingService rankingService;

    private static final Logger logger = LoggerFactory.getLogger(RankingController.class);

    private final FeatureRepository featureRepository;


    public RankingController(RankingService rankingService, FeatureRepository featureRepository) {
        this.rankingService = rankingService;
        this.featureRepository = featureRepository;
    }

    @GetMapping("/scores")
    public ResponseEntity<?> getAllPlotScores() {
        logger.info("Request received to get all saved plot scores.");
        try {
            RankingCriteria criteria = new RankingCriteria();
            List<Object[]> results = featureRepository.findAllPlotScores(
                    criteria.getPlotFeatureTypeValue(),
                    criteria.getFeatureTypePropertyKey()
            );

            List<Map<String, Object>> scores = results.stream()
                    .filter(row -> row != null && row.length >= 2 && row[0] != null && row[1] != null)
                    .map(row -> {
                        Map<String, Object> scoreMap = new HashMap<>();
                        scoreMap.put("id_sub", (String) row[0]);
                        scoreMap.put("score", ((Number) row[1]).doubleValue());
                        return scoreMap;
                    })
                    .collect(Collectors.toList());

            logger.info("Returning {} saved plot scores.", scores.size());
            return ResponseEntity.ok(scores);

        } catch (Exception e) {
            logger.error("Error fetching saved plot scores", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("error", "Ошибка при получении сохраненных рейтингов: " + e.getMessage()));
        }
    }

    @PostMapping("/calculate")
    public ResponseEntity<?> calculateAndSaveRanking(@RequestBody(required = false) RankingCriteria criteria) {
        RankingCriteria effectiveCriteria = (criteria != null) ? criteria : new RankingCriteria();
        logger.info("Received request to calculate and save ranking with criteria: {}", effectiveCriteria);

        try {
            int updatedCount = rankingService.calculateAndSaveRankings(effectiveCriteria);
            logger.info("Ranking calculation finished. Updated {} plots.", updatedCount);
            return ResponseEntity.ok().body(Map.of(
                    "message", "Расчет и сохранение рейтинга успешно завершены.",
                    "updatedPlots", updatedCount
            ));
        } catch (Exception e) {
            logger.error("Error during ranking calculation and saving", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("error", "Ошибка при расчете рейтинга: " + e.getMessage()));
        }
    }

    @PostMapping("/reset")
    public ResponseEntity<?> resetRanking() {
        logger.warn("Received request to reset all plot rankings!");
        try {
            RankingCriteria defaultCriteria = new RankingCriteria(); // Создаем критерии (можно дефолтные)
            int resetCount = rankingService.resetAllPlotRankings(defaultCriteria);

            logger.info("Ranking reset finished. Reset score for {} plots.", resetCount);
            return ResponseEntity.ok().body(Map.of(
                    "message", "Рейтинг успешно сброшен.",
                    "resetPlots", resetCount
            ));
        } catch (Exception e) {
            logger.error("Error during ranking reset", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("error", "Ошибка при сбросе рейтинга: " + e.getMessage()));
        }
    }
}