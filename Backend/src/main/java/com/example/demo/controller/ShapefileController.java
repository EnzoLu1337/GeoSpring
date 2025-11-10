package com.example.demo.controller;

import com.example.demo.entity.FileEntity;
import com.example.demo.entity.FeatureEntity;
import com.example.demo.repository.FileRepository;
import com.example.demo.repository.FeatureRepository;
import com.example.demo.service.ShapefileService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils; // Импортируем StringUtils
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Set; // Добавим Set для допустимых типов

@RestController
@RequestMapping("/api")
@CrossOrigin(origins = "*")
public class ShapefileController {

    private static final Logger logger = LoggerFactory.getLogger(ShapefileController.class);

    private static final Set<String> ALLOWED_FEATURE_TYPES = Set.of("land_plot", "water_channel");
    private final ShapefileService shapefileService;
    private final FileRepository fileRepository;
    private final FeatureRepository featureRepository;

    public ShapefileController(ShapefileService shapefileService,
                               FileRepository fileRepository,
                               FeatureRepository featureRepository) {
        this.shapefileService = shapefileService;
        this.fileRepository = fileRepository;
        this.featureRepository = featureRepository;
    }

    @PostMapping("/upload")
    public ResponseEntity<?> uploadShapefile(
            @RequestParam("file") MultipartFile file,
            @RequestParam("featureType") String featureType) {

        // --- Валидация входных данных ---
        if (file.isEmpty()) {
            return ResponseEntity.badRequest().body("Файл не может быть пустым");
        }
        if (file.getContentType() == null ||
                (!file.getContentType().equals("application/zip") && !file.getContentType().equals("application/x-zip-compressed"))) {
            logger.warn("Invalid file type uploaded: {}", file.getContentType());
            return ResponseEntity.badRequest().body("Неверный тип файла. Пожалуйста, загрузите ZIP архив.");
        }
        // Проверка featureType на пустоту и допустимое значение
        if (!StringUtils.hasText(featureType)) {
            return ResponseEntity.badRequest().body("Параметр 'featureType' не может быть пустым.");
        }
        if (!ALLOWED_FEATURE_TYPES.contains(featureType.toLowerCase())) { // Приводим к нижнему регистру для сравнения
            logger.warn("Invalid featureType provided: {}", featureType);
            return ResponseEntity.badRequest().body("Недопустимое значение для 'featureType'. Допустимые значения: " + ALLOWED_FEATURE_TYPES);
        }
        // --- Конец валидации ---

        logger.info("Received file upload: {}, size: {}, requested featureType: {}",
                file.getOriginalFilename(), file.getSize(), featureType);

        try {
            // Передаем featureType в сервис
            String geoJsonResult = shapefileService.processUpload(file, featureType);
            // Возвращаем GeoJSON в теле ответа при успехе
            return ResponseEntity.ok().body(geoJsonResult);

        } catch (ShapefileService.DuplicateFileException | ShapefileService.DuplicateDataException e) {
            logger.warn("Upload failed: {}", e.getMessage());
            return ResponseEntity.badRequest().body(e.getMessage());
        } catch (Exception e) {
            logger.error("Internal server error during file upload", e);
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            return ResponseEntity.internalServerError()
                    .body("Ошибка обработки: " + cause.getMessage());
        }
    }

    @GetMapping("/files")
    public ResponseEntity<List<FileEntity>> getAllFiles() {
        return ResponseEntity.ok(fileRepository.findAll());
    }

    @GetMapping("/files/{id}/features")
    public ResponseEntity<List<FeatureEntity>> getFeatures(@PathVariable Long id) {
        if (!fileRepository.existsById(id)) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(featureRepository.findByFileId(id));
    }
}