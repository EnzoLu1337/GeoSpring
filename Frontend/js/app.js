// ==================================================================
//                      Инициализация и Константы
// ==================================================================

// Инициализация карты Leaflet
const map = L.map('map').setView([53.1951, 50.1003], 10); // Самара по умолчанию

// Глобальные переменные состояния
let geoJsonLayers = {}; // Хранит статически загруженные слои { layerName: { layer: L.GeoJSON, featureType: string } }
let bboxManagedLayer = null; // Хранит слой, управляемый BBox-запросами
let plotLayersMap = new Map(); // Хранит карту plotId (id_sub как строка) -> featureLayer для ВСЕХ видимых участков
let currentChart = null;       // Экземпляр графика Chart.js
let isRankingApplied = false;  // Флаг состояния отображения рейтинга
let lastLoadedBounds = null;   // Хранит границы последнего успешного запроса BBox

// Ключ свойства для типа объекта в GeoJSON properties
const FEATURE_TYPE_PROPERTY_KEY = 'featureType';
// Ключ свойства для ID участка в GeoJSON properties (используем id_sub)
const PLOT_ID_PROPERTY_KEY = 'id_sub';
// Ключ свойства для рейтинга, который приходит с бэкенда
const RANKING_SCORE_PROPERTY_KEY = 'ranking_score';

// URL бэкенда
const API_BASE_URL = 'http://localhost:8080/api';

// Стили по типам объектов
const FEATURE_STYLES = {
    'land_plot': { color: '#f0ad4e', weight: 1.5, opacity: 0.8, fillColor: '#f0ad4e', fillOpacity: 0.15 },
    'water_channel': { color: '#0275d8', weight: 1.5, opacity: 0.7, fillColor: '#0275d8', fillOpacity: 0.3 },
    'unknown': { color: '#5bc0de', weight: 1, opacity: 0.6, fillColor: '#5bc0de', fillOpacity: 0.1 },
    'default': { color: '#6c757d', weight: 1, opacity: 0.6, fillColor: '#6c757d', fillOpacity: 0.1 }
};

const CLUSTER_HIGHLIGHT_STYLE = {
    color: '#ff00ff', // Яркий цвет обводки (например, пурпурный)
    weight: 3,       // Сделать обводку толще
    dashArray: '5, 5' // Сделать пунктирной (опционально)
};

// Стили для режима рейтинга
const RANKING_STYLE_BASE = { weight: 1, opacity: 0.9, fillOpacity: 0.7 };
const RANKING_STYLE_NON_PLOT = { color: '#cccccc', weight: 1, opacity: 0.4, fillOpacity: 0.1 };
const RANKING_COLORS = { HIGH: '#00ff00', MEDIUM: '#ffff00', LOW: '#ff0000', NODATA: '#cccccc' };

// Стили для поиска
const SEARCH_OPACITY = { MATCH: 0.8, NOMATCH: 0.2 };
const SEARCH_FILL_OPACITY = { MATCH: 0.3, NOMATCH: 0.1 };

// Задержка debounce для BBox запросов (в миллисекундах)
const DEBOUNCE_DELAY = 500;


// ==================================================================
//                      Получение ссылок на DOM элементы
// ==================================================================

const loadingElement = document.getElementById('loading');
const loadingText = document.getElementById('loadingText');
const searchInput = document.getElementById('searchInput');
const fileInput = document.getElementById('fileInput');
const featureTypeSelect = document.getElementById('featureTypeSelect');
const uploadButton = document.getElementById('uploadButton');
const rankButtonBase = document.getElementById('rankButtonBase'); // Основная кнопка dropdown
const calculateRankButton = document.getElementById('calculateRankButton'); // Пункт меню "Рассчитать"
const showRankButton = document.getElementById('showRankButton'); // Пункт меню "Рассчитать"
const resetRankStyleButton = document.getElementById('resetRankStyleButton'); // Пункт меню "Сбросить стиль"
const resetRankDbButton = document.getElementById('resetRankDbButton'); // Ссылка на кнопку сброса в БД (если она есть в HTML)
const rankingLegend = document.getElementById('rankingLegend');
const alertContainer = document.getElementById('alertContainer');
let chartCanvas = null;
try {
    chartCanvas = document.getElementById('propertyChart').getContext('2d');
} catch (e) {
    console.warn("Canvas element with id 'propertyChart' not found.");
}


// ==================================================================
//                      Базовый слой карты
// ==================================================================

L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png', {
    maxZoom: 19,
    attribution: '© OpenStreetMap contributors'
}).addTo(map);


// ==================================================================
//                      Вспомогательные функции
// ==================================================================

/**
 * Создает debounced-версию функции.
 * @param {Function} func Исходная функция.
 * @param {number} wait Задержка в мс.
 * @param {boolean} immediate Вызвать сразу.
 * @returns {Function} Debounced-функция.
 */
function debounce(func, wait, immediate) {
    let timeout;
    return function executedFunction() {
        const context = this;
        const args = arguments;
        const later = function() {
            timeout = null;
            if (!immediate) func.apply(context, args);
        };
        const callNow = immediate && !timeout;
        clearTimeout(timeout);
        timeout = setTimeout(later, wait);
        if (callNow) func.apply(context, args);
    };
};

/**
 * Получает ID владельца из свойств фичи.
 * Использует ownerPropertyKey из объекта RankingCriteria.
 * @param {object} feature GeoJSON фича.
 * @param {RankingCriteria} criteria Объект с критериями (нужен ownerPropertyKey).
 * @returns {string|null} ID владельца или null.
 */
function getOwnerIdFromFeature(feature, criteria) {
    if (!criteria || !criteria.ownerPropertyKey || !feature?.properties) {
        return null;
    }
    const ownerId = feature.properties[criteria.ownerPropertyKey];
    return ownerId != null ? String(ownerId) : null;
}

/**
 * Показывает/скрывает индикатор загрузки.
 * @param {boolean} show Показать/скрыть.
 * @param {string} [text='Обработка данных...'] Текст.
 */
function toggleLoading(show, text = 'Обработка данных...') {
    if (loadingElement && loadingText) {
        loadingText.textContent = text;
        loadingElement.classList.toggle('d-none', !show);
    }
}

/**
 * Показывает уведомление (alert).
 * @param {string} message Сообщение.
 * @param {'success'|'info'|'warning'|'danger'} [type='danger'] Тип.
 */
function showAlert(message, type = 'danger') {
    if (!alertContainer) return;
    const alert = document.createElement('div');
    alert.className = `alert alert-${type} alert-dismissible fade show m-2`;
    alert.role = 'alert';
    alert.innerHTML = `
        ${message}
        <button type="button" class="btn-close" data-bs-dismiss="alert" aria-label="Close"></button>
    `;
    alertContainer.prepend(alert);
    setTimeout(() => {
        try {
            // Используем getOrCreateInstance для совместимости с разными версиями Bootstrap
            const bsAlert = bootstrap.Alert.getOrCreateInstance(alert);
            if (bsAlert) {
                bsAlert.close();
            } else if (alert.parentElement) { // Проверка на случай, если элемент уже удален
                 alert.remove();
            }
        } catch (e) {
            // Если алерт уже удален вручную или другим скриптом
            if (alert.parentElement) {
                alert.remove();
            }
            // console.warn("Could not close alert automatically:", e);
        }
    }, 7000); // Автоскрытие через 7 секунд
}

/**
 * Обновляет состояние кнопки "Загрузить".
 */
function updateUploadButtonState() {
    if (!fileInput || !featureTypeSelect || !uploadButton) return;
    const fileSelected = fileInput.files.length > 0;
    const typeSelected = featureTypeSelect.value !== "";
    uploadButton.disabled = !(fileSelected && typeSelected);
}

/**
 * Обновляет состояние основной кнопки "Рейтинг" (dropdown).
 */
function checkRankButtonState() {
    if (!rankButtonBase) return;
    // Кнопка активна, если на карте есть хотя бы один участок
    const hasPlotLayers = plotLayersMap.size > 0;
    rankButtonBase.disabled = !hasPlotLayers;
    // Если участков нет, а стиль рейтинга был применен, сбрасываем его
    if (!hasPlotLayers && isRankingApplied) {
        console.log("No plots found on map, clearing ranking state if applied.");
        clearRankingStyles();
    }
}

/**
 * Получает ID участка (id_sub) из GeoJSON фичи как строку.
 * @param {object} feature GeoJSON фича.
 * @returns {string|null} ID участка (id_sub) или null.
 */
function getPlotIdFromFeature(feature) {
    // Используем optional chaining для безопасного доступа
    if (!feature?.properties?.[PLOT_ID_PROPERTY_KEY]) return null;
    return String(feature.properties[PLOT_ID_PROPERTY_KEY]);
}

/**
 * Возвращает цвет из градиента Red -> Yellow -> Green на основе значения и диапазона.
 * @param {number|null} score Текущее значение рейтинга.
 * @param {number} minScore Мин. значение рейтинга в глобальном наборе.
 * @param {number} maxScore Макс. значение рейтинга в глобальном наборе.
 * @returns {string} Цвет в hex формате (#RRGGBB).
 */
function getGradientColor(score, minScore, maxScore) {
    if (score == null || isNaN(score) || minScore == null || maxScore == null || isNaN(minScore) || isNaN(maxScore)) {
        return RANKING_COLORS.NODATA; // Серый для неопределенных
    }
    const delta = maxScore - minScore;
    // Если диапазон очень мал (все значения почти одинаковы)
    if (delta <= 1e-9) {
        // Возвращаем цвет в зависимости от положения единственного значения относительно середины (0.5)
        // Это допущение, можно вернуть просто MEDIUM
        return score > (minScore + maxScore) / 2 ? RANKING_COLORS.HIGH : (score < (minScore + maxScore) / 2 ? RANKING_COLORS.LOW : RANKING_COLORS.MEDIUM);
    }
    // Нормализуем оценку внутри функции относительно реального диапазона [0, 1]
    const normalizedScore = (score - minScore) / delta;
    const clampedScore = Math.max(0, Math.min(1, normalizedScore)); // Ограничиваем [0, 1]

    let r, g, b;
    if (clampedScore < 0.5) { // Red -> Yellow
        const t = clampedScore * 2; r = 255; g = Math.round(255 * t); b = 0;
    } else { // Yellow -> Green
        const t = (clampedScore - 0.5) * 2; r = Math.round(255 * (1 - t)); g = 255; b = 0;
    }
    const toHex = (c) => c.toString(16).padStart(2, '0'); // Вспомогательная функция для hex
    return `#${toHex(r)}${toHex(g)}${toHex(b)}`;
}

/**
 * Проверяет, изменились ли границы карты достаточно сильно для перезагрузки данных.
 * @param {L.LatLngBounds | null} oldBounds Предыдущие границы.
 * @param {L.LatLngBounds | null} newBounds Текущие границы.
 * @param {number} tolerance Относительный допуск для смещения/изменения размера (0.0 - 1.0).
 * @returns {boolean} true, если границы изменились значительно.
 */
function haveBoundsChangedSignificantly(oldBounds, newBounds, tolerance = 0.2) {
    if (!oldBounds) return true; // Если старых границ нет, считаем, что изменились
    if (!newBounds || typeof newBounds.isValid !== 'function' || !newBounds.isValid()) {
        console.warn("Invalid newBounds received in haveBoundsChangedSignificantly");
        return true; // Если новые границы некорректны, лучше перезагрузить
    }
    try {
        // Сравниваем по центру и размеру
        const oldCenter = oldBounds.getCenter();
        const newCenter = newBounds.getCenter();
        const oldSize = oldBounds.getEast() - oldBounds.getWest(); // Приблиз. размер по долготе
        const newSize = newBounds.getEast() - newBounds.getWest();

        const centerShiftMeters = oldCenter.distanceTo(newCenter);
        // Порог смещения - % от размера старого окна (переводим градусы в метры грубо)
        const sizeThresholdMeters = (oldSize * 111000 * Math.cos(oldCenter.lat * Math.PI / 180)) * tolerance;

        const sizeChangeRatio = Math.abs(newSize - oldSize) / Math.max(oldSize, 1e-6);

        const changed = centerShiftMeters > sizeThresholdMeters || sizeChangeRatio > tolerance;

        // if (changed) console.log(`Bounds changed: Center Shift: ${centerShiftMeters.toFixed(0)}m (thr: ${sizeThresholdMeters.toFixed(0)}m), Size Ratio: ${sizeChangeRatio.toFixed(2)}`);
        return changed;
    } catch (e) {
        console.error("Error comparing bounds:", e, oldBounds, newBounds);
        return true; // Перезагружаем при ошибке сравнения
    }
}

// ==================================================================
//                      Основные функции приложения
// ==================================================================

/** Инициализация приложения: загрузка данных для начального вида карты. */
async function initApp() {
    console.log("Initializing map...");
    // Небольшая задержка перед первой загрузкой, чтобы карта успела отрендериться
    setTimeout(() => {
         try {
            const initialBounds = map.getBounds();
            if (initialBounds?.isValid()) { // Проверка с optional chaining
                 console.log("Loading initial BBox data...");
                 debouncedLoadDataForBounds(initialBounds);
            } else {
                 console.warn("Map bounds not valid on init.");
                 checkRankButtonState();
            }
        } catch(e) {
             console.error("Error getting initial map bounds:", e);
             checkRankButtonState();
        }
    }, 500);
}

/** Обработка загрузки файла. */
async function handleFileUpload(file, featureType) {
    toggleLoading(true, `Загрузка ${file.name}...`);
    const formData = new FormData();
    formData.append('file', file);
    formData.append('featureType', featureType);
    try {
        const response = await fetch(`${API_BASE_URL}/upload`, { method: 'POST', body: formData });
        if (fileInput) fileInput.value = ''; // Очистка инпута
        updateUploadButtonState(); // Обновление кнопки загрузки

        if (!response.ok) {
             let errorMsg = `Ошибка сервера ${response.status}`;
             try { // Пытаемся извлечь сообщение об ошибке из ответа
                 const errData = await response.json();
                 errorMsg += `: ${errData.error || errData.message || response.statusText}`;
             } catch (e) { errorMsg += `: ${response.statusText}`; }
             throw new Error(errorMsg);
         }
        const geoJsonResult = await response.json();
        // Проверка, что ответ содержит валидный GeoJSON с фичами
        if (!geoJsonResult?.features?.length) {
             showAlert(`Файл ${file.name} обработан, но не содержит гео-объектов.`, 'warning'); return;
        }
        showAlert(`Файл ${file.name} успешно обработан.`, 'success');
        const layerName = `${featureType}: ${file.name}`; // Имя слоя = тип + имя файла
        addGeoJsonLayer(geoJsonResult, layerName, featureType); // Добавляем как статический слой
    } catch (error) {
        console.error('Ошибка загрузки файла:', error);
        showAlert(`Ошибка загрузки файла ${file.name}: ${error.message || 'Неизвестная ошибка'}`, 'danger');
    } finally {
        toggleLoading(false);
    }
}

/**
 * Создает слой L.geoJSON, применяя стиль по типу объекта и сохраняя исходные стили.
 * Добавляет рейтинг в popup, если он есть в свойствах.
 * @param {object} geoJson GeoJSON FeatureCollection.
 * @param {string} layerNameForLog Имя для логгирования.
 * @returns {L.GeoJSON|null} Созданный слой.
 */
function createGeoJsonLayerFromData(geoJson, layerNameForLog) {
    if (!geoJson?.features) { console.warn(`Invalid GeoJSON data for ${layerNameForLog}`); return null; }
    // Определяем общий тип слоя (для логгирования/доп. логики)
    const layerFeatureType = geoJson.features[0]?.properties?.[FEATURE_TYPE_PROPERTY_KEY] || 'unknown';
    // console.log(`Creating layer '${layerNameForLog}' (type: ${layerFeatureType})`);
    const originalStylesForLayer = new Map(); // Карта для хранения стилей фич этого слоя

    try {
        const layer = L.geoJSON(geoJson, {
            // Функция стиля, применяемая к каждой фиче
            style: (feature) => {
                const fType = feature.properties?.[FEATURE_TYPE_PROPERTY_KEY] || 'unknown';
                return FEATURE_STYLES[fType] || FEATURE_STYLES['default']; // Возвращаем стиль по типу
            },
            // Функция, выполняемая для каждой фичи
            onEachFeature: (feature, layerInstance) => {
                const fType = feature.properties?.[FEATURE_TYPE_PROPERTY_KEY] || 'unknown';

                // 1. Настройка всплывающего окна (Popup)
                if (feature.properties) {
                    // Формируем основной контент popup из свойств
                    const popupContent = Object.entries(feature.properties)
                        // Фильтруем системные/ненужные ключи
                        .filter(([key]) => ![
                            FEATURE_TYPE_PROPERTY_KEY,
                            PLOT_ID_PROPERTY_KEY,
                            RANKING_SCORE_PROPERTY_KEY, // Не показываем рейтинг здесь, добавим отдельно
                            'db_id' // Пример другого системного поля
                            ].includes(key) && !key.startsWith('r_') && !key.startsWith('l_'))
                        .map(([key, value]) => {
                             let displayValue = String(value);
                             if (displayValue.length > 100) displayValue = displayValue.substring(0, 97) + '...'; // Обрезаем длинные строки
                             if (displayValue.includes(';')) displayValue = displayValue.split(';').map(s => s.trim()).filter(s => s).join(', '); // Форматируем списки
                             return `<b>${key}:</b> ${displayValue}`; // Формат ключ: значение
                        }).join('<br>'); // Разделяем строки

                     // Добавляем рейтинг в конец popup, если он есть и является числом
                     const rankScore = feature.properties[RANKING_SCORE_PROPERTY_KEY];
                     const popupRank = (typeof rankScore === 'number' && !isNaN(rankScore))
                        ? `<hr><b>Рейтинг:</b> ${rankScore.toFixed(4)}` // Форматируем до 4 знаков
                        : ''; // Пустая строка, если рейтинга нет

                     // Привязываем popup к слою фичи
                     layerInstance.bindPopup((popupContent || "Нет данных") + popupRank);
                }

                // 2. Сохранение оригинального стиля фичи
                const layerId = layerInstance._leaflet_id; // Уникальный ID фичи в Leaflet
                const currentFeatureStyle = FEATURE_STYLES[fType] || FEATURE_STYLES['default']; // Стиль, который был применен
                originalStylesForLayer.set(layerId, JSON.parse(JSON.stringify(currentFeatureStyle))); // Сохраняем копию стиля

                // 3. Обновление карты участков (plotLayersMap)
                if (fType === 'land_plot') {
                    const plotId = getPlotIdFromFeature(feature); // Получаем id_sub
                    if (plotId != null) {
                        plotLayersMap.set(plotId, layerInstance); // Добавляем или обновляем слой для этого ID
                    }
                }
            }
        });
        // Сохраняем карту оригинальных стилей и тип слоя внутри объекта слоя Leaflet
        layer.originalStyles = originalStylesForLayer;
        layer.layerFeatureType = layerFeatureType;
        return layer; // Возвращаем созданный слой
    } catch (error) {
        console.error(`Error creating GeoJSON layer ${layerNameForLog}:`, error);
        return null; // Возвращаем null при ошибке
    }
}

/** Добавляет СТАТИЧЕСКИЙ GeoJSON слой на карту (из файла). */
function addGeoJsonLayer(geoJson, layerName, featureType) {
    // Удаление существующего статического слоя с таким же именем
    if (geoJsonLayers[layerName]) {
        const existingLayerData = geoJsonLayers[layerName];
        console.log(`Removing existing static layer: ${layerName}`);
        // Очистка plotLayersMap от фич удаляемого слоя
        if (existingLayerData.layer.eachLayer) {
            existingLayerData.layer.eachLayer(featureLayer => {
                if (existingLayerData.featureType === 'land_plot') {
                    const plotId = getPlotIdFromFeature(featureLayer.feature);
                    if (plotId != null && plotLayersMap.get(plotId) === featureLayer) {
                        plotLayersMap.delete(plotId);
                    }
                }
            });
        }
        // Удаление слоя с карты
        try { map.removeLayer(existingLayerData.layer); } catch(e) { console.warn("Error removing old layer:", e); }
        delete geoJsonLayers[layerName]; // Удаление из хранилища статических слоев
        // console.log(`Static layer removed. Plots map size: ${plotLayersMap.size}`);
    }
    // Создание нового слоя
    const newLayer = createGeoJsonLayerFromData(geoJson, layerName);
    if (newLayer) {
        newLayer.addTo(map); // Добавление на карту
        // Сохранение информации о статическом слое
        geoJsonLayers[layerName] = { layer: newLayer, featureType: featureType };
        console.log(`Added static layer: ${layerName} (type: ${featureType}). Plots: ${plotLayersMap.size}`);
        // Приближение карты к границам нового слоя
        if (geoJson.features.length > 0) {
             try {
                 const bounds = newLayer.getBounds();
                 if (bounds?.isValid()) map.flyToBounds(bounds, { padding: [50, 50], maxZoom: 16, duration: 0.5 });
            } catch (e) { console.warn(`Could not fly to bounds for ${layerName}:`, e); }
        }
        updateChart(geoJson); // Обновление графика статистики
        checkRankButtonState(); // Проверка доступности кнопки рейтинга
    }
}

/** Загружает GeoJSON данные для видимых границ и обновляет слой bboxManagedLayer. */
async function loadDataForBounds(bounds) {
    if (!bounds?.isValid()) { console.warn("Invalid bounds for loadData"); return; } // Проверка bounds
    const minLat = bounds.getSouthWest().lat; const minLon = bounds.getSouthWest().lng;
    const maxLat = bounds.getNorthEast().lat; const maxLon = bounds.getNorthEast().lng;
    if (maxLon <= minLon || maxLat <= minLat) { console.warn("Invalid bounds order"); return; } // Проверка порядка координат
    toggleLoading(true, 'Обновление данных...');
    const apiUrl = `${API_BASE_URL}/geojson/bbox?minLon=${minLon}&minLat=${minLat}&maxLon=${maxLon}&maxLat=${maxLat}`;
    let requestSucceeded = false;

    try {
        const response = await fetch(apiUrl);
        if (!response.ok) { // Обработка неудачного HTTP ответа
            let errorMsg = `Ошибка сервера ${response.status}`;
            try { errorMsg += `: ${(await response.json()).error || await response.text()}`; } catch (e) {}
            throw new Error(errorMsg);
        }
        const geoJsonCollection = await response.json();

        // 1. Удаляем СТАРЫЙ слой, управляемый BBox
        if (bboxManagedLayer) {
            if (bboxManagedLayer.eachLayer) { // Очистка plotLayersMap
                 bboxManagedLayer.eachLayer(featureLayer => {
                    const fType = featureLayer.feature?.properties?.[FEATURE_TYPE_PROPERTY_KEY] || 'unknown';
                    if (fType === 'land_plot') {
                        const plotId = getPlotIdFromFeature(featureLayer.feature);
                        if (plotId != null && plotLayersMap.get(plotId) === featureLayer) plotLayersMap.delete(plotId);
                    }
                 });
            }
            try { map.removeLayer(bboxManagedLayer); } catch (e) { console.warn("Error removing old BBox layer:", e); }
            bboxManagedLayer = null;
            // console.log("Removed previous bboxManagedLayer.");
        }

        // 2. Создаем и добавляем НОВЫЙ слой, если данные пришли
        if (geoJsonCollection?.features?.length > 0) {
            const newLayer = createGeoJsonLayerFromData(geoJsonCollection, "BBox Layer");
             if (newLayer) {
                bboxManagedLayer = newLayer; // Сохраняем ссылку
                bboxManagedLayer.addTo(map); // Добавляем на карту
                console.log(`Updated BBox layer: ${geoJsonCollection.features.length} features. Plots: ${plotLayersMap.size}`);
                // Применяем текущий режим отображения (рейтинг или поиск)
                if (isRankingApplied) { applyRankingStyles(); } else { handleSearch(searchInput?.value || ''); }
                requestSucceeded = true; // Флаг успеха
             }
        } else { // Если данных для этой области нет
            console.log("No features found for the current bounds.");
            if (isRankingApplied) clearRankingStyles(); // Сбрасываем стиль, если был активен рейтинг
            requestSucceeded = true; // Запрос успешен, но данных нет
        }
    } catch (error) {
        console.error('Ошибка загрузки BBox:', error);
        showAlert(error.message || 'Не удалось обновить данные карты.', 'warning');
    } finally  {
        toggleLoading(false); // Скрываем индикатор
        checkRankButtonState(); // Проверяем кнопку рейтинга
        if (requestSucceeded) { lastLoadedBounds = bounds; } // Обновляем границы только при успехе
    }
}

/**
 * Запрашивает ВСЕ сохраненные рейтинги, рассчитывает глобальный диапазон,
 * применяет стили рейтинга к ВИДИМЫМ участкам И ВЫДЕЛЯЕТ связанные участки одного владельца.
 * ВЫЗЫВАЕТСЯ БЕЗ АРГУМЕНТОВ.
 */
async function applyRankingStyles() {
    console.log("--- Applying ranking styles (fetching global scores + owner highlight) ---");

    // Функция для стилизации не-участков (применяется в конце)
    const applyNonPlotRankingStyle = (layer) => {
        if (!layer?.eachLayer) return;
        layer.eachLayer(fLayer => {
            const fType = fLayer.feature?.properties?.[FEATURE_TYPE_PROPERTY_KEY] || 'unknown';
            // Применяем стиль только если это НЕ участок
            if (fType !== 'land_plot') {
                try {
                    fLayer.setStyle(RANKING_STYLE_NON_PLOT);
                } catch (e) {
                    console.error("Error applying non-plot style:", e);
                }
            }
        });
    };

    // Если на карте нет видимых участков, просто стилизуем не-участки и выходим
    if (plotLayersMap.size === 0) {
        console.log("No plots on map to apply ranking styles.");
        Object.values(geoJsonLayers).forEach(lData => applyNonPlotRankingStyle(lData.layer));
        applyNonPlotRankingStyle(bboxManagedLayer);
        // Убедимся, что легенда скрыта и кнопка сброшена, если участков нет
        if(rankingLegend) rankingLegend.classList.add('d-none');
        if(rankButtonBase) {
            rankButtonBase.textContent = 'Рейтинг';
            rankButtonBase.classList.replace('btn-secondary', 'btn-primary');
        }
        isRankingApplied = false; // Сбрасываем флаг, т.к. нечего отображать
        return;
    }

    toggleLoading(true, 'Применение стилей рейтинга...');
    let globalMinScore = Infinity;
    let globalMaxScore = -Infinity;
    let fetchError = null;

    // --- Шаг 1: Получение глобального диапазона рейтинга ---
    try {
        console.log("Step 1: Fetching global scores...");
        const response = await fetch(`${API_BASE_URL}/ranking/scores`);
        if (!response.ok) {
            const errData = await response.json().catch(() => ({ error: `Ошибка ${response.status}` }));
            throw new Error(errData.error || `Ошибка ${response.status}`);
        }
        const allScoresData = await response.json();
        console.log(`Fetched ${allScoresData.length} global scores.`);

        // Расчет глобального min/max
        if (allScoresData?.length > 0) {
            allScoresData.forEach(item => {
                const score = item.score;
                if (typeof score === 'number' && !isNaN(score)) {
                    if (score < globalMinScore) globalMinScore = score;
                    if (score > globalMaxScore) globalMaxScore = score;
                }
            });
            // Коррекция диапазона, если он некорректный или слишком узкий
            if (globalMinScore === Infinity || globalMaxScore === -Infinity || Math.abs(globalMaxScore - globalMinScore) < 1e-9) {
                 console.log("Adjusting global range...");
                 const firstValidScore = allScoresData.find(item => typeof item.score === 'number')?.score ?? 0;
                 globalMinScore = Math.min(0, firstValidScore); globalMaxScore = Math.max(1, firstValidScore);
            }
             console.log(`Global score range calculated: [${globalMinScore}, ${globalMaxScore}]`);
        } else {
            console.warn("No global scores received. Using default range [0, 1].");
            globalMinScore = 0; globalMaxScore = 1;
        }
    } catch (error) {
        console.error("Error fetching global scores:", error);
        fetchError = error; globalMinScore = 0; globalMaxScore = 1; // Дефолт при ошибке
        showAlert(`Не удалось получить диапазон рейтинга: ${error.message}`, 'warning');
    }
    // --- Конец Шага 1 ---

    // --- Шаг 2: Применение базовых стилей рейтинга (цвет заливки) к видимым участкам ---
    console.log("Step 2: Applying base ranking styles (fill color)...");
    let stylesAppliedCount = 0; let noDataCount = 0;
    plotLayersMap.forEach((featureLayer, plotId) => {
        const score = featureLayer.feature?.properties?.[RANKING_SCORE_PROPERTY_KEY];
        let style;
        // Определяем цвет на основе глобального диапазона, даже если была ошибка fetch (будет NODATA)
        const color = getGradientColor(score, globalMinScore, globalMaxScore);
        style = { ...RANKING_STYLE_BASE, color: color, fillColor: color }; // Базовый стиль + цвет

        if (typeof score === 'number' && !isNaN(score) && !fetchError) { // Считаем успешным, только если не было ошибки и скор валиден
            stylesAppliedCount++;
        } else { // Либо нет скора, либо ошибка fetch -> стиль NODATA
            style = { ...RANKING_STYLE_BASE, color: RANKING_COLORS.NODATA, fillColor: RANKING_COLORS.NODATA, opacity: 0.6, fillOpacity: 0.3 };
            noDataCount++;
        }
        try { featureLayer.setStyle(style); } catch (e) { console.error(`Error setting base style ${plotId}:`, e); }
    });
    console.log(`Base styles applied: ${stylesAppliedCount} with color, ${noDataCount} NODATA.`);
    // --- Конец Шага 2 ---

    // --- Шаг 3: Поиск и выделение связанных участков ОДНОГО владельца ---

    // Применяем стиль выделения к сгруппированным участкам
    clusteredPlotIds.forEach(plotId => {
        const featureLayer = plotLayersMap.get(plotId);
        if (featureLayer) {
            try {
                // Получаем стиль, который был применен на Шаге 2 (с цветом рейтинга)
                // В Leaflet 1.x стиль хранится в options
                const currentStyle = featureLayer.options.style || featureLayer.options; // Берем текущий стиль
                // Комбинируем текущий стиль со стилем выделения
                // Свойства из CLUSTER_HIGHLIGHT_STYLE перезапишут соответствующие свойства в currentStyle
                const highlightedStyle = {
                    ...currentStyle,
                    ...CLUSTER_HIGHLIGHT_STYLE
                };
                featureLayer.setStyle(highlightedStyle); // Применяем комбинированный стиль
            } catch(e) {
                 console.error(`Error applying highlight style to plot ${plotId}:`, e);
            }
        }
    });
    // --- Конец Шага 3 ---

    // --- Шаг 4: Стилизация НЕ УЧАСТКОВ ---
    console.log("Step 4: Applying non-plot styles...");
    Object.values(geoJsonLayers).forEach(lData => applyNonPlotRankingStyle(lData.layer));
    applyNonPlotRankingStyle(bboxManagedLayer);
    // --- Конец Шага 4 ---

    toggleLoading(false); // Скрываем индикатор загрузки
    console.log("--- Finished applying ranking styles (global + highlight) ---");
}

/** Сбрасывает стили всех фич к их исходному состоянию и обновляет кнопку. */
function clearRankingStyles() {
    // Проверяем, есть ли что сбрасывать
    if (!isRankingApplied && Object.keys(geoJsonLayers).length === 0 && !bboxManagedLayer) return;
    console.log("Clearing ranking/search styles...");
    let stylesResetCount = 0;
    // Функция восстановления стиля для одной фичи
    const restoreStyle = (featureLayer, originalStyleMap) => {
         const layerId = featureLayer._leaflet_id;
         const originalStyle = originalStyleMap?.get(layerId); // Используем optional chaining
         try {
             if (originalStyle) {
                 featureLayer.setStyle(originalStyle);
             } else { // Если оригинальный стиль не найден (маловероятно)
                 const fType = featureLayer.feature?.properties?.[FEATURE_TYPE_PROPERTY_KEY] || 'unknown';
                 featureLayer.setStyle(FEATURE_STYLES[fType] || FEATURE_STYLES['default']);
             }
             stylesResetCount++;
         } catch (e) {
             console.error(`Error restoring style ${layerId}:`, e);
             // Попытка применить самый базовый стиль при ошибке
             try { featureLayer.setStyle(FEATURE_STYLES['default']); } catch(e2) {}
         }
    };
    // Восстанавливаем стили для статических слоев
    Object.values(geoJsonLayers).forEach(layerData => {
        const layer = layerData.layer;
        const originalStyles = layer?.originalStyles; // Стили хранятся в слое
        if (layer?.eachLayer && originalStyles) {
            layer.eachLayer(featureLayer => restoreStyle(featureLayer, originalStyles));
        }
    });
    // Восстанавливаем стили для BBox-слоя
    if (bboxManagedLayer?.eachLayer) {
        const originalStyles = bboxManagedLayer.originalStyles;
        if (originalStyles) {
            bboxManagedLayer.eachLayer(featureLayer => restoreStyle(featureLayer, originalStyles));
        }
    }
    // Сброс состояния UI
    if(rankingLegend) rankingLegend.classList.add('d-none');
    isRankingApplied = false; // Сбрасываем флаг
    if(rankButtonBase) { // Обновляем вид основной кнопки
        rankButtonBase.textContent = 'Рейтинг';
        rankButtonBase.classList.replace('btn-secondary', 'btn-primary');
    }
    // console.log(`Styles reset approx ${stylesResetCount} features.`);
}

/** Обновляет гистограмму частоты свойств для переданного GeoJSON. */
function updateChart(geoJson) {
    if (currentChart) { currentChart.destroy(); currentChart = null; } // Уничтожаем старый график
    const ctx = chartCanvas; // Контекст canvas
    // Проверка наличия контекста и данных
    if (!ctx || !geoJson?.features?.length) {
        if(ctx) ctx.clearRect(0, 0, ctx.canvas.width, ctx.canvas.height); // Очищаем, если есть контекст, но нет данных
        // console.log("No features or canvas not found to update chart.");
        return;
    }
    ctx.clearRect(0, 0, ctx.canvas.width, ctx.canvas.height); // Очищаем перед отрисовкой

    // Считаем частоту свойств, исключая системные
    const propertiesCount = geoJson.features.reduce((acc, f) => {
        if (f.properties) {
            Object.keys(f.properties)
                  .filter(key => ![
                      FEATURE_TYPE_PROPERTY_KEY, PLOT_ID_PROPERTY_KEY, RANKING_SCORE_PROPERTY_KEY,
                      'comment', 'geometry', 'db_id' // Доп. системные поля
                    ].includes(key) && !key.startsWith('r_') && !key.startsWith('l_'))
                  .forEach(key => { acc[key] = (acc[key] || 0) + 1; });
        } return acc;
    }, {});

    // Сортируем свойства по убыванию частоты
    const sortedProperties = Object.entries(propertiesCount).sort(([,a],[,b]) => b-a);
    const labels = sortedProperties.map(([key]) => key); // Метки (названия свойств)
    const data = sortedProperties.map(([,value]) => value); // Данные (частота)

    if (labels.length === 0) { console.log("No relevant properties for chart."); return; } // Если нет свойств для отображения

    // Создаем новый график
    try {
        currentChart = new Chart(ctx, {
            type: 'bar', // Тип графика - столбчатый
            data: {
                labels: labels, // Метки по оси Y
                datasets: [{
                    label: 'Частота свойств', // Легенда набора данных
                    data: data, // Данные
                    backgroundColor: 'rgba(54, 162, 235, 0.6)', // Цвет заливки
                    borderColor: 'rgba(54, 162, 235, 1)', // Цвет обводки
                    borderWidth: 1 // Ширина обводки
                }]
            },
            options: {
                indexAxis: 'y', // Горизонтальные столбцы
                scales: { // Настройки осей
                     x: { beginAtZero: true, ticks: { stepSize: 1, precision: 0 } }, // Ось X (частота)
                     y: { ticks: { autoSkip: false } } // Ось Y (свойства) - не пропускать метки
                },
                plugins: { // Плагины
                     legend: { display: false }, // Скрыть легенду набора данных
                     title: { display: true, text: 'Частота свойств слоя' } // Заголовок графика
                },
                maintainAspectRatio: false // Не сохранять соотношение сторон, растягивать по контейнеру
            }
        });
    } catch (e) {
        console.error("Error creating chart:", e); // Логгирование ошибки создания графика
    }
}

/** Выполняет поиск по свойствам и изменяет прозрачность фич. */
function handleSearch(query) {
    const lowerCaseQuery = query ? query.toLowerCase().trim() : "";
    // Если активен режим рейтинга, поиск не меняет стили
    if (isRankingApplied) {
        if(lowerCaseQuery) {
           console.log("Search does not change styles while ranking is active.");
           // Можно показать временное уведомление
           // showAlert("Сначала сбросьте стиль рейтинга для поиска.", "info");
        }
        return;
    }
    // console.log(`Searching for: "${lowerCaseQuery}"`);
    let featuresFound = 0;
    // Функция для применения стиля поиска к одной фиче
    const applySearchStyle = (featureLayer, originalStyleMap) => {
        const layerId = featureLayer._leaflet_id;
        const originalStyle = originalStyleMap?.get(layerId); // Исходный стиль
        if (!originalStyle) return; // Пропускаем, если нет стиля

        let match = false; // Флаг совпадения
        if (lowerCaseQuery && featureLayer.feature?.properties) { // Ищем, если запрос не пуст
             match = Object.values(featureLayer.feature.properties).some(v =>
                 v != null && String(v).toLowerCase().includes(lowerCaseQuery)
             );
             if (match) featuresFound++;
        } else { // Если запрос пуст, считаем совпадением (сброс прозрачности)
             match = true;
        }
        // Применяем стиль: исходный стиль + измененная прозрачность
        try {
             featureLayer.setStyle({
                 ...originalStyle, // Копируем все исходные свойства стиля
                 opacity: match ? (originalStyle.opacity ?? 0.7) : SEARCH_OPACITY.NOMATCH, // Прозрачность контура
                 fillOpacity: match ? (originalStyle.fillOpacity ?? 0.2) : SEARCH_FILL_OPACITY.NOMATCH // Прозрачность заливки
             });
        } catch(e) { console.error(`Error applying search style ${layerId}:`, e); }
    };
    // Применяем ко всем статическим слоям
    Object.values(geoJsonLayers).forEach(lData => {
        const layer = lData.layer; const originalStyles = layer?.originalStyles;
        if (layer?.eachLayer && originalStyles) {
            layer.eachLayer(featureLayer => applySearchStyle(featureLayer, originalStyles));
        }
    });
    // Применяем к BBox слою
    if (bboxManagedLayer?.eachLayer) {
        const originalStyles = bboxManagedLayer.originalStyles;
        if (originalStyles) {
            bboxManagedLayer.eachLayer(featureLayer => applySearchStyle(featureLayer, originalStyles));
        }
    }
    // if(lowerCaseQuery) console.log(`Search found ${featuresFound} features.`);
}


// ==================================================================
//                      Назначение обработчиков событий
// ==================================================================

// Выбор файла и типа для загрузки
if (fileInput) fileInput.addEventListener('change', updateUploadButtonState);
if (featureTypeSelect) featureTypeSelect.addEventListener('change', updateUploadButtonState);

// Кнопка "Загрузить"
if (uploadButton) {
    uploadButton.addEventListener('click', () => {
        const file = fileInput?.files[0]; // Проверка наличия fileInput
        const selectedType = featureTypeSelect?.value; // Проверка наличия featureTypeSelect
        if (!file) { showAlert('Выберите ZIP-файл.', 'warning'); return; }
        if (!selectedType) { showAlert('Выберите тип объектов.', 'warning'); return; }
        handleFileUpload(file, selectedType);
    });
}

// Поле поиска
if (searchInput) {
    let searchTimeout;
    searchInput.addEventListener('input', (e) => {
        clearTimeout(searchTimeout);
        const query = e.target.value;
        // Поиск с задержкой debounce
        searchTimeout = setTimeout(() => { handleSearch(query); }, 300);
    });
}

// Пункт меню "Рассчитать и показать" рейтинг
if (calculateRankButton) {
    calculateRankButton.addEventListener('click', (e) => {
        e.preventDefault(); // Предотвращаем стандартное действие ссылки
        if (rankButtonBase?.disabled) return; // Не выполняем, если кнопка заблокирована
        console.log("Calculate Rank button clicked.");
        toggleLoading(true, "Расчет и сохранение рейтинга...");
        const criteria = new RankingCriteria(); // Используем дефолтные критерии

        // Запрос на бэкенд для расчета и сохранения
        fetch(`${API_BASE_URL}/ranking/calculate`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(criteria)
        })
        .then(response => { // Обработка ответа
            if (!response.ok) { // Если статус не 2xx
                 // Пытаемся получить сообщение об ошибке из JSON
                 return response.json().then(err => { throw new Error(err.error || `Ошибка ${response.status}`) });
            }
            return response.json(); // Возвращаем JSON с результатом
        })
        .then(data => { // Успешный ответ
            showAlert(data.message || "Рейтинг рассчитан.", 'success');
            isRankingApplied = true; // Устанавливаем флаг режима рейтинга
            // Обновляем UI кнопки и легенды
            if(rankButtonBase) { rankButtonBase.textContent = 'Рейтинг (Активен)'; rankButtonBase.classList.replace('btn-primary', 'btn-secondary'); }
            if(rankingLegend) rankingLegend.classList.remove('d-none');
            // Инициируем обновление данных на карте, чтобы показать новые скоры
            console.log("Triggering map refresh for new scores...");
            lastLoadedBounds = null; // Сброс для гарантированной перезагрузки
            loadDataForBounds(map.getBounds()); // Запрос данных для текущей области
        })
        .catch(error => { // Обработка ошибок fetch или парсинга JSON
            console.error("Calculate Rank Error:", error);
            showAlert(`Ошибка расчета рейтинга: ${error.message}`, 'danger');
            clearRankingStyles(); // Сбрасываем стиль при ошибке
        })
        // finally не нужен, т.к. toggleLoading(false) вызывается в loadDataForBounds
    });
}

if (showRankButton) {
    showRankButton.addEventListener('click', (e) => {
        e.preventDefault(); // Предотвращаем стандартное действие ссылки
        if (rankButtonBase?.disabled) return; // Не выполняем, если кнопка заблокирована
        console.log("Show Rank button clicked.");
        toggleLoading(true, "Запрос и отображение рейтинга...");
        const criteria = new RankingCriteria(); // Используем дефолтные критерии

        // Запрос на бэкенд для расчета и сохранения
        fetch(`${API_BASE_URL}/ranking/scores`, {
            method: 'GET',
            headers: { 'Content-Type': 'application/json' },
            //body: JSON.stringify(criteria)
        })
        .then(response => { // Обработка ответа
            if (!response.ok) { // Если статус не 2xx
                 // Пытаемся получить сообщение об ошибке из JSON
                 return response.json().then(err => { throw new Error(err.error || `Ошибка ${response.status}`) });
            }
            return response.json(); // Возвращаем JSON с результатом
        })
        .then(data => { // Успешный ответ
            showAlert(data.message || "Рейтинг получен.", 'success');
            isRankingApplied = true; // Устанавливаем флаг режима рейтинга
            // Обновляем UI кнопки и легенды
            if(rankButtonBase) { rankButtonBase.textContent = 'Рейтинг (Активен)'; rankButtonBase.classList.replace('btn-primary', 'btn-secondary'); }
            if(rankingLegend) rankingLegend.classList.remove('d-none');
            // Инициируем обновление данных на карте, чтобы показать новые скоры
            console.log("Triggering map refresh for new scores...");
            lastLoadedBounds = null; // Сброс для гарантированной перезагрузки
            loadDataForBounds(map.getBounds()); // Запрос данных для текущей области
        })
        .catch(error => { // Обработка ошибок fetch или парсинга JSON
            console.error("Calculate Rank Error:", error);
            showAlert(`Ошибка расчета рейтинга: ${error.message}`, 'danger');
            clearRankingStyles(); // Сбрасываем стиль при ошибке
        })
        // finally не нужен, т.к. toggleLoading(false) вызывается в loadDataForBounds
    });
}

// Пункт меню "Сбросить стиль"
if (resetRankStyleButton) {
    resetRankStyleButton.addEventListener('click', (e) => {
        e.preventDefault(); // Предотвращаем стандартное действие ссылки
        if (rankButtonBase?.disabled) return; // Не выполняем, если кнопка заблокирована
        console.log("Reset Rank Style button clicked.");
        clearRankingStyles(); // Сбрасываем стили и флаг isRankingApplied
        handleSearch(searchInput?.value || ''); // Переприменяем поиск (если он был)
    });
}

// Опциональный обработчик для пункта меню "Сбросить рейтинг в БД"
if (resetRankDbButton) {
    resetRankDbButton.addEventListener('click', (e) => {
        e.preventDefault();
        if (rankButtonBase?.disabled) return;
        // Запрашиваем подтверждение у пользователя
        if (confirm("Вы уверены, что хотите сбросить ВСЕ сохраненные значения рейтинга в базе данных? Это действие необратимо.")) {
            toggleLoading(true, "Сброс рейтинга в БД...");
            fetch(`${API_BASE_URL}/ranking/reset`, { method: 'POST' })
                .then(res => {
                    if (!res.ok) return res.json().then(err => { throw new Error(err.error || `Ошибка ${res.status}`) });
                    return res.json();
                })
                .then(data => {
                    showAlert(data.message || "Рейтинг в БД сброшен.", 'info');
                    // После сброса в БД, сбрасываем и стиль на карте
                    clearRankingStyles();
                    handleSearch(searchInput?.value || ''); // Переприменяем поиск
                })
                .catch(err => {
                    console.error("Error resetting DB rank", err);
                    showAlert(err.message || 'Ошибка сброса рейтинга в БД.', 'danger');
                })
                .finally(() => toggleLoading(false));
        }
    });
}

// Debounced-функция для загрузки данных по BBox
const debouncedLoadDataForBounds = debounce((bounds) => {
    loadDataForBounds(bounds);
}, DEBOUNCE_DELAY);

// Слушатели событий карты для обновления данных при перемещении/зуме
map.on('moveend zoomend', function(e) {
    try {
        const currentBounds = map.getBounds();
        // Перезагружаем данные только если границы изменились значительно
        if (currentBounds && haveBoundsChangedSignificantly(lastLoadedBounds, currentBounds)) {
            // console.log(`Map view changed significantly (${e.type}), triggering load.`);
            debouncedLoadDataForBounds(currentBounds);
        } else {
            // console.log(`Map view change (${e.type}) insignificant, skipping load.`);
        }
    } catch (error) {
        console.error("Error handling map event:", error);
        // Можно попробовать перезагрузить в случае ошибки получения границ
        debouncedLoadDataForBounds(map.getBounds());
    }
});


// ==================================================================
//                      Класс для критериев (на фронте)
// ==================================================================

// Используется для отправки запроса на расчет рейтинга
class RankingCriteria {
    constructor() {
        this.weightArea = 0.4; this.weightDistance = 0.4; this.weightCluster = 0.2;
        this.featureTypePropertyKey = FEATURE_TYPE_PROPERTY_KEY;
        this.plotFeatureTypeValue = 'land_plot';
        this.channelFeatureTypeValue = 'water_channel';
        this.ownerPropertyKey = 'land_inn'; // <<< ВАЖНО: Убедитесь, что этот ключ соответствует вашим данным
        this.clusterRadiusMeters = 500.0;
    }
}


// ==================================================================
//                      Запуск приложения
// ==================================================================

// Установка начального состояния UI и запуск первой загрузки данных
updateUploadButtonState();
checkRankButtonState();
initApp();