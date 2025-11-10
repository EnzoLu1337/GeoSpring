package com.example.demo.service;

import com.example.demo.entity.FileEntity;
import com.example.demo.entity.FeatureEntity;
import com.example.demo.repository.FileRepository;
import com.example.demo.repository.FeatureRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.geotools.data.FileDataStore;
import org.geotools.data.FileDataStoreFinder;
import org.geotools.data.simple.SimpleFeatureIterator; // Используем итератор
import org.geotools.data.simple.SimpleFeatureSource;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.simplify.TopologyPreservingSimplifier; // Для упрощения
import org.locationtech.jts.io.WKTWriter; // Для получения WKT для хеша
import org.opengis.feature.Property; // Импорт Property
import org.opengis.feature.simple.SimpleFeature; // Импорт SimpleFeature
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.DigestUtils;
import org.springframework.util.CollectionUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

@Service
public class ShapefileService {

    private static final Logger logger = LoggerFactory.getLogger(ShapefileService.class);

    private final FileRepository fileRepository;
    private final FeatureRepository featureRepository;
    private final ObjectMapper objectMapper;

    @PersistenceContext
    private EntityManager entityManager; // Для очистки кэша

    private static final String FEATURE_TYPE_PROPERTY_KEY = "featureType";
    private static final int BATCH_SIZE = 50000; // Размер батча для проверки хешей
    private static final double SIMPLIFICATION_TOLERANCE_DEGREES = 0.00005; // Допуск упрощения

    // --- БЕЛЫЙ СПИСОК РАЗРЕШЕННЫХ КОЛОНОК (в нижнем регистре!) ---
    private static final Set<String> ALLOWED_DBF_COLUMNS = Set.of(
            // Ключи для идентификации и связи:
            "id_sub",      // Ключ ID участка
            "land_inn",    // Ключ ИНН владельца/землепользователя для участков
            "cad_num",     // Кадастровый номер
            "oktmo",
            "r_inn",       // ИНН правообладателя? (очистится до одного значения)
            "r_kpp",
            "l_area",      // Площадь из атрибута? (очистится)
            "r_form",
            "r_name",
            "r_ogrn",
            "comment",
            "l_start",
            "r_right",
            "r_start",
            "area_doc",    // Площадь по документу (числовая)
            "l_finish",
            "land_kpp",
            "r_finish",
            "land_name",
            "land_ogrn",
            "land_type",   // Числовой тип?
            "rgis_code",
            "l_doc_name",
            "l_doc_type",
            "land_right",
            "onfarm_cod",
            "r_doc_name",
            "r_doc_type",
            "spec_value",
            "status_isp"
    );

    public ShapefileService(FileRepository fileRepository,
                            FeatureRepository featureRepository,
                            ObjectMapper objectMapper) {
        this.fileRepository = fileRepository;
        this.featureRepository = featureRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public String processUpload(MultipartFile file, String featureType) throws Exception {
        Path tempDir = null;
        FileEntity fileEntity = null;
        byte[] fileBytes = file.getBytes();
        String zipFileHash = DigestUtils.md5DigestAsHex(fileBytes);
        logger.info("Processing file: {}, size: {}, zipHash: {}, assigned featureType: {}",
                file.getOriginalFilename(), file.getSize(), zipFileHash, featureType);

        if (fileRepository.existsByZipHash(zipFileHash)) {
            logger.warn("File with zipHash {} already exists.", zipFileHash);
            throw new DuplicateFileException("Этот ZIP-файл уже был загружен ранее.");
        }

        try {
            tempDir = Files.createTempDirectory("shape_upload_" + UUID.randomUUID());
            extractZip(fileBytes, tempDir);
            File shpFile = findShpFile(tempDir)
                    .orElseThrow(() -> new RuntimeException("SHP file not found in the archive"));

            fileEntity = new FileEntity();
            fileEntity.setFileName(file.getOriginalFilename());
            fileEntity.setUploadDate(LocalDateTime.now());
            fileEntity.setZipHash(zipFileHash);
            fileEntity.setContentHash(null); // Нет полного GeoJSON

            FileEntity savedFile = fileRepository.save(fileEntity);
            logger.info("Saved FileEntity with ID: {}", savedFile.getId());

            int savedFeaturesCount = processAndSaveFeaturesStream(shpFile, savedFile, featureType);
            logger.info("Stream processing complete. Saved {} new unique features for file ID: {}",
                    savedFeaturesCount, savedFile.getId());

            if (savedFeaturesCount == 0 && featureRepository.countByFileId(savedFile.getId()) == 0) {
                logger.info("No new features added and no previous features exist for file ID {}.", savedFile.getId());

            }

            return null;

        } catch (DuplicateDataException e) {
            logger.warn("Duplicate data detected for file ID {}: {}", (fileEntity != null ? fileEntity.getId() : "N/A"), e.getMessage());
            if (fileEntity != null && fileEntity.getId() != null && featureRepository.countByFileId(fileEntity.getId()) == 0) {
                fileRepository.delete(fileEntity);
                logger.info("Deleted FileEntity ID {} because all data was duplicate.", fileEntity.getId());
            }
            throw e;
        } catch (Exception e) {
            logger.error("Error processing shapefile upload zipHash {} type {}: {}", zipFileHash, featureType, e.getMessage(), e);
            if (fileEntity != null && fileEntity.getId() != null) {
                try {
                    if (fileRepository.existsById(fileEntity.getId())) {
                        fileRepository.deleteById(fileEntity.getId());
                        logger.info("Deleted FileEntity ID {} due to processing error.", fileEntity.getId());
                    }
                } catch (Exception deleteEx) { logger.error("Failed to delete FileEntity ID {}", fileEntity.getId(), deleteEx); }
            }
            throw new RuntimeException("Ошибка обработки shapefile: " + e.getMessage(), e);
        } finally {
            cleanupResources(tempDir);
        }
    }


    /**
     * Обрабатывает фичи из Shapefile ПОТОКОВО: читает по одной, СОХРАНЯЕТ ТОЛЬКО
     * РАЗРЕШЕННЫЕ атрибуты, очищает свойства, упрощает геометрию, вычисляет хеш,
     * проверяет на дубликаты и сохраняет новые.
     */
    private int processAndSaveFeaturesStream(File shpFile, FileEntity savedFile, String featureType) throws Exception {
        FileDataStore store = null;
        SimpleFeatureIterator iterator = null;
        WKTWriter wktWriter = new WKTWriter();
        Set<String> currentFeatureHashes = new HashSet<>();
        Map<String, FeatureDataHolder> potentialFeatures = new LinkedHashMap<>();

        logger.debug("Step 1: Stream reading features... (File ID: {}, Type: {})", savedFile.getId(), featureType);
        try {
            store = FileDataStoreFinder.getDataStore(shpFile);
            if (store == null) throw new IOException("Could not create DataStore for " + shpFile.getName());
            SimpleFeatureSource featureSource = store.getFeatureSource();
            iterator = featureSource.getFeatures().features();

            while (iterator.hasNext()) {
                SimpleFeature feature = iterator.next();
                try {
                    // 1. Извлечение и ФИЛЬТРАЦИЯ по БЕЛОМУ СПИСКУ
                    Map<String, Object> filteredProps = new HashMap<>();
                    for (Property prop : feature.getProperties()) {
                        if (prop.getValue() instanceof Geometry) continue; // Пропускаем геометрию

                        String propName = prop.getName().getLocalPart();
                        String propNameLower = propName.toLowerCase();

                        // СОХРАНЯЕМ, только если имя в белом списке
                        if (ALLOWED_DBF_COLUMNS.contains(propNameLower)) {
                            filteredProps.put(propName, prop.getValue()); // Используем оригинальное имя ключа
                        } else {
                            // logger.trace("Ignoring property '{}' (not allowed)", propName);
                        }
                    }

                    // 2. Очищаем ТОЛЬКО разрешенные свойства от повторений ';'
                    Map<String, Object> cleanedProps = cleanProperties(filteredProps);
                    cleanedProps.put(FEATURE_TYPE_PROPERTY_KEY, featureType); // Добавляем наш тип

                    // 3. Геометрия и упрощение
                    Geometry originalGeometry = (Geometry) feature.getDefaultGeometry();
                    Geometry geometryToUse = simplifyGeometry(originalGeometry);

                    // 4. Хеширование (используем cleanedProps и geometryToUse)
                    String cleanedPropertiesString = objectMapper.writeValueAsString(cleanedProps);
                    String geometryWkt = (geometryToUse != null) ? wktWriter.write(geometryToUse) : "null";
                    String featureDataForHash = cleanedPropertiesString + geometryWkt;
                    String featureHash = DigestUtils.md5DigestAsHex(featureDataForHash.getBytes());

                    // 5. Сохраняем потенциальные данные
                    if (currentFeatureHashes.add(featureHash)) {
                        potentialFeatures.put(featureHash, new FeatureDataHolder(cleanedProps, geometryToUse));
                    }

                } catch (Exception e) {
                    logger.error("Failed to process feature ID {} from file ID {}: {}", feature.getID(), savedFile.getId(), e.getMessage(), e);
                }
            }

        } finally { // Гарантированное закрытие ресурсов
            if (iterator != null) {
                try { iterator.close(); logger.debug("Closed FeatureIterator."); }
                catch (Exception e) { logger.error("Error closing FeatureIterator", e); }
            }
            if (store != null) {
                try { store.dispose(); logger.debug("Disposed FileDataStore."); }
                catch (Exception e) { logger.error("Error disposing FileDataStore", e); }
            }
        }

        logger.debug("Step 2: Found {} unique potential features in the file.", potentialFeatures.size());
        if (potentialFeatures.isEmpty()) {
            logger.info("No processable features found in file ID {}.", savedFile.getId());
            return 0;
        }

        // 3. Проверка хешей с базой данных
        Set<String> existingDbHashes = new HashSet<>();
        List<String> currentHashesList = new ArrayList<>(potentialFeatures.keySet());
        logger.info("Step 3: Checking {} unique feature hashes against database...", currentHashesList.size());
        for (int i = 0; i < currentHashesList.size(); i += BATCH_SIZE) {
            int end = Math.min(i + BATCH_SIZE, currentHashesList.size());
            List<String> batch = currentHashesList.subList(i, end);
            if (!batch.isEmpty()) {
                Set<String> batchResult = featureRepository.findExistingDataHashes(new HashSet<>(batch));
                if (!CollectionUtils.isEmpty(batchResult)) existingDbHashes.addAll(batchResult);
            }
        }
        logger.info("Found {} existing feature hashes in the database.", existingDbHashes.size());

        // 4. Определяем новые хеши
        Set<String> newFeatureHashes = new HashSet<>(potentialFeatures.keySet());
        newFeatureHashes.removeAll(existingDbHashes);

        if (newFeatureHashes.isEmpty()) {
            logger.info("No new unique features to add from file ID {} for featureType {}.", savedFile.getId(), featureType);
            if (existingDbHashes.size() == currentFeatureHashes.size()) {
                throw new DuplicateDataException("Все уникальные объекты из этого файла для типа '" + featureType + "' уже существуют.");
            }
            return 0;
        }
        logger.info("Step 4: Identified {} new unique features to save.", newFeatureHashes.size());

        // 5. Создаем сущности только для новых фич
        List<FeatureEntity> newFeatureEntities = new ArrayList<>(newFeatureHashes.size());
        logger.debug("Step 5: Creating FeatureEntity objects for new features...");
        for (String newHash : newFeatureHashes) {
            FeatureDataHolder data = potentialFeatures.get(newHash);
            if (data == null) continue;
            try {
                FeatureEntity entity = new FeatureEntity();
                entity.setFile(savedFile);
                entity.setDataHash(newHash);
                entity.setGeometry(data.getGeometry());   // Упрощенная геометрия
                entity.setProperties(data.getProperties()); // Очищенные и отфильтрованные свойства
                newFeatureEntities.add(entity);
            } catch (Exception e) { logger.error("Failed to create FeatureEntity for hash {}: {}", newHash, e.getMessage(), e); }
        }

        // 6. Пакетное сохранение и очистка контекста
        int savedCount = 0;
        if (!newFeatureEntities.isEmpty()) {
            try {
                logger.info("Step 6: Saving {} new FeatureEntity objects...", newFeatureEntities.size());
                featureRepository.saveAll(newFeatureEntities);
                savedCount = newFeatureEntities.size();
                logger.info("Successfully saved {} new features.", savedCount);
                logger.debug("Flushing and clearing EntityManager...");
                entityManager.flush();
                entityManager.clear();
                logger.debug("EntityManager flushed and cleared.");
            } catch (Exception e) {
                logger.error("Error during batch save for file ID {}", savedFile.getId(), e);
                throw new RuntimeException("Ошибка при сохранении гео-объектов: " + e.getMessage(), e);
            }
        } else {
            logger.warn("Step 6: No new FeatureEntities were prepared for saving.");
        }
        return savedCount;
    }


    // Вспомогательный внутренний класс для хранения данных фичи
    private static class FeatureDataHolder {
        private final Map<String, Object> properties;
        private final Geometry geometry;
        public FeatureDataHolder(Map<String, Object> properties, Geometry geometry) {
            this.properties = properties; this.geometry = geometry;
        }
        public Map<String, Object> getProperties() { return properties; }
        public Geometry getGeometry() { return geometry; }
    }

    // Метод для упрощения геометрии
    private Geometry simplifyGeometry(Geometry originalGeometry) {
        if (originalGeometry == null || SIMPLIFICATION_TOLERANCE_DEGREES <= 0) return originalGeometry;
        String geomType = originalGeometry.getGeometryType();
        if (geomType.contains("Polygon") || geomType.contains("LineString") || geomType.contains("LinearRing")) {
            try {
                Geometry simplified = TopologyPreservingSimplifier.simplify(originalGeometry, SIMPLIFICATION_TOLERANCE_DEGREES);
                if (simplified != null && simplified.isValid()) return simplified;
                else { logger.warn("Simplification failed or result invalid for type {}, using original.", geomType); return originalGeometry; }
            } catch (Exception e) { logger.error("Error simplifying geometry type {}. Using original.", geomType, e); return originalGeometry; }
        } else return originalGeometry;
    }

    // Метод для очистки свойств от повторений через ';'
    private Map<String, Object> cleanProperties(Map<String, Object> originalProps) {
        if (originalProps == null || originalProps.isEmpty()) return new HashMap<>();
        Map<String, Object> cleanedProps = new HashMap<>();
        for (Map.Entry<String, Object> entry : originalProps.entrySet()) {
            String key = entry.getKey(); Object value = entry.getValue();
            if (value instanceof String) {
                String stringValue = (String) value;
                if (stringValue.contains(";")) {
                    String[] parts = stringValue.split(";", -1);
                    cleanedProps.put(key, (parts.length > 0) ? parts[0].trim() : "");
                } else cleanedProps.put(key, stringValue.trim());
            } else cleanedProps.put(key, value);
        }
        return cleanedProps;
    }

    private void extractZip(byte[] fileBytes, Path tempDir) throws IOException {
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(fileBytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                Path filePath = tempDir.resolve(entry.getName());
                if (!filePath.normalize().startsWith(tempDir.normalize())) { throw new IOException("Bad zip entry: " + entry.getName()); }
                if (entry.isDirectory()) { Files.createDirectories(filePath); }
                else {
                    if (filePath.getParent() != null) Files.createDirectories(filePath.getParent());
                    try (OutputStream fos = Files.newOutputStream(filePath)) {
                        byte[] buffer = new byte[1024]; int len;
                        while ((len = zis.read(buffer)) > 0) fos.write(buffer, 0, len);
                    }
                }
                zis.closeEntry();
            }
        }
    }

    private Optional<File> findShpFile(Path dir) {
        try (var stream = Files.list(dir)) {
            return stream.filter(path -> !Files.isDirectory(path)).map(Path::toFile)
                    .filter(f -> f.getName().toLowerCase().endsWith(".shp")).findFirst();
        } catch (IOException e) { logger.error("Error finding SHP file in directory {}", dir, e); return Optional.empty(); }
    }

    private void cleanupResources(Path tempDir) {
        if (tempDir != null) {
            try {
                logger.debug("Cleaning up temporary directory: {}", tempDir);
                Files.walk(tempDir).sorted(Comparator.reverseOrder()).map(Path::toFile)
                        .forEach(file -> { if (!file.delete()) logger.warn("Could not delete temp file: {}", file.getAbsolutePath()); });
                logger.debug("Successfully cleaned up temporary directory: {}", tempDir);
            } catch (IOException e) { logger.error("Error cleaning up temp directory: {}", tempDir, e); }
        }
    }

    public static class DuplicateFileException extends Exception { public DuplicateFileException(String message) { super(message); } }
    public static class DuplicateDataException extends Exception { public DuplicateDataException(String message) { super(message); } }
    public static class NoNewDataException extends Exception { public NoNewDataException(String message) { super(message); } }
}