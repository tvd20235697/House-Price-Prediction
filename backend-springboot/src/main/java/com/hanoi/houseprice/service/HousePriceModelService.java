package com.hanoi.houseprice.service;

import com.hanoi.houseprice.dto.MetadataResponse;
import com.hanoi.houseprice.dto.PredictionRequest;
import com.hanoi.houseprice.dto.PredictionResponse;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class HousePriceModelService {
    private static final String AREA = "Diện tích";
    private static final String PRICE = "Giá phòng";
    private static final String DAY = "Ngày";
    private static final String MONTH = "Tháng";
    private static final String YEAR = "Năm";
    private static final List<String> DISPLAY_DISTRICTS = List.of(
            "Ba Đình",
            "Bắc Từ Liêm",
            "Cầu Giấy",
            "Đống Đa",
            "Hai Bà Trưng",
            "Hà Đông",
            "Hoàn Kiếm",
            "Hoàng Mai",
            "Long Biên",
            "Nam Từ Liêm",
            "Tây Hồ",
            "Thanh Xuân",
            "Hà Nội"
    );

    @Value("${app.dataset.path:../houseprice_dataset.csv}")
    private String datasetPath;

    private final List<String> featureNames = new ArrayList<>();
    private final List<String> districts = new ArrayList<>();
    private final Map<String, String> normalizedDistrictToFeature = new HashMap<>();
    private double[] minValues;
    private double[] maxValues;
    private double[] weights;
    private double bias;
    private int trainingRows;
    private double averagePrice;
    private double averageArea;
    private double minPrice;
    private double maxPrice;
    private double residualRmse = 1.5;
    private final List<Map<String, Object>> districtAverages = new ArrayList<>();
    private final List<Map<String, Object>> priceBuckets = new ArrayList<>();
    private final List<Map<String, Object>> areaPricePoints = new ArrayList<>();

    @PostConstruct
    public void train() throws IOException {
        Path path = resolveDatasetPath();
        if (!Files.exists(path)) {
            throw new IOException("Dataset not found: " + path.toAbsolutePath());
        }

        List<Map<String, String>> rows = readCsv(path);
        if (rows.isEmpty()) {
            throw new IOException("Dataset is empty: " + path.toAbsolutePath());
        }

        featureNames.clear();
        for (String column : rows.get(0).keySet()) {
            if (!PRICE.equals(column)) {
                featureNames.add(column);
            }
        }

        buildDistrictList();
        double[][] x = new double[rows.size()][featureNames.size()];
        double[] y = new double[rows.size()];

        for (int rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
            Map<String, String> row = rows.get(rowIndex);
            y[rowIndex] = parseDouble(row.get(PRICE));
            for (int featureIndex = 0; featureIndex < featureNames.size(); featureIndex++) {
                x[rowIndex][featureIndex] = parseDouble(row.get(featureNames.get(featureIndex)));
            }
        }

        trainingRows = rows.size();
        averagePrice = mean(y);
        minPrice = min(y);
        maxPrice = max(y);
        averageArea = averageColumn(x, featureNames.indexOf(AREA));
        buildDashboardStats(x, y);
        fitMinMax(x);
        double[][] scaledX = scale(x);
        fitLinearRegression(scaledX, y);
        residualRmse = calculateRmse(scaledX, y);
    }

    private Path resolveDatasetPath() throws IOException {
        List<Path> candidates = List.of(
                Path.of(datasetPath).normalize(),
                Path.of("houseprice_dataset.csv").normalize(),
                Path.of("../houseprice_dataset.csv").normalize()
        );
        for (Path candidate : candidates) {
            if (Files.exists(candidate)) {
                return candidate;
            }
        }
        throw new IOException("Dataset not found. Tried: " + candidates);
    }

    public PredictionResponse predict(PredictionRequest request) {
        double[] rawFeatures = buildFeatureVector(request);
        double[] scaledFeatures = scaleOne(rawFeatures);
        double prediction = bias;
        for (int i = 0; i < weights.length; i++) {
            prediction += weights[i] * scaledFeatures[i];
        }

        double finalPrediction = clamp(prediction, 0.5, 200.0);
        double interval = Math.max(0.8, residualRmse);
        return new PredictionResponse(
                round(finalPrediction),
                round(Math.max(0.5, finalPrediction - interval)),
                round(finalPrediction + interval),
                "triệu VND/tháng",
                "Linear Regression trained from houseprice_dataset.csv",
                trainingRows
        );
    }

    public MetadataResponse metadata() {
        return new MetadataResponse(
                districts,
                trainingRows,
                featureNames.size(),
                round(averagePrice),
                round(averageArea),
                round(minPrice),
                round(maxPrice),
                districtAverages,
                priceBuckets,
                areaPricePoints
        );
    }

    private void buildDashboardStats(double[][] x, double[] y) {
        districtAverages.clear();
        priceBuckets.clear();
        areaPricePoints.clear();

        Map<String, double[]> districtTotals = new HashMap<>();
        for (int i = 0; i < x.length; i++) {
            String district = detectDistrict(x[i]);
            districtTotals.putIfAbsent(district, new double[]{0.0, 0.0});
            districtTotals.get(district)[0] += y[i];
            districtTotals.get(district)[1] += 1.0;
        }

        districtTotals.entrySet().stream()
                .filter(entry -> entry.getValue()[1] >= 1.0)
                .sorted((a, b) -> Double.compare(
                        b.getValue()[0] / b.getValue()[1],
                        a.getValue()[0] / a.getValue()[1]
                ))
                .limit(8)
                .forEach(entry -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("district", entry.getKey());
                    item.put("averagePrice", round(entry.getValue()[0] / entry.getValue()[1]));
                    item.put("count", (int) entry.getValue()[1]);
                    districtAverages.add(item);
                });

        double[][] bucketDefinitions = {
                {0, 2},
                {2, 4},
                {4, 6},
                {6, 8},
                {8, 10},
                {10, 15},
                {15, 999}
        };
        int[] counts = new int[bucketDefinitions.length];
        for (double price : y) {
            for (int i = 0; i < bucketDefinitions.length; i++) {
                if (price >= bucketDefinitions[i][0] && price < bucketDefinitions[i][1]) {
                    counts[i]++;
                    break;
                }
            }
        }
        for (int i = 0; i < bucketDefinitions.length; i++) {
            Map<String, Object> item = new LinkedHashMap<>();
            String label = bucketDefinitions[i][1] > 100 ? "15+" : formatBucket(bucketDefinitions[i][0], bucketDefinitions[i][1]);
            item.put("label", label);
            item.put("count", counts[i]);
            priceBuckets.add(item);
        }

        int areaIndex = featureNames.indexOf(AREA);
        int maxPoints = Math.min(70, x.length);
        for (int i = 0; i < maxPoints; i++) {
            Map<String, Object> point = new LinkedHashMap<>();
            point.put("area", round(x[i][areaIndex]));
            point.put("price", round(y[i]));
            point.put("district", detectDistrict(x[i]));
            areaPricePoints.add(point);
        }
    }

    private String detectDistrict(double[] row) {
        for (String district : districts) {
            String featureName = normalizedDistrictToFeature.getOrDefault(normalizeLabel(district), district);
            int index = featureNames.indexOf(featureName);
            if (index >= 0 && row[index] >= 0.5) {
                return district;
            }
        }
        return "Hà Nội";
    }

    private String formatBucket(double from, double to) {
        return String.format(Locale.ROOT, "%.0f-%.0f", from, to);
    }

    private void buildDistrictList() {
        districts.clear();
        normalizedDistrictToFeature.clear();
        Map<String, String> displayByNormalized = new HashMap<>();
        for (String displayDistrict : DISPLAY_DISTRICTS) {
            displayByNormalized.put(normalizeLabel(displayDistrict), displayDistrict);
        }
        for (String feature : featureNames) {
            if (!List.of(AREA, DAY, MONTH, YEAR).contains(feature)) {
                String normalizedFeature = normalizeLabel(feature);
                if (displayByNormalized.containsKey(normalizedFeature)) {
                    String displayName = displayByNormalized.get(normalizedFeature);
                    if (!districts.contains(displayName)) {
                        districts.add(displayName);
                    }
                    normalizedDistrictToFeature.put(normalizedFeature, feature);
                    normalizedDistrictToFeature.put(normalizeLabel(displayName), feature);
                }
            }
        }
        districts.sort(Comparator.naturalOrder());
    }

    private double[] buildFeatureVector(PredictionRequest request) {
        double[] features = new double[featureNames.size()];
        String districtFeature = normalizedDistrictToFeature.getOrDefault(
                normalizeLabel(request.getDistrict()),
                request.getDistrict()
        );

        for (int i = 0; i < featureNames.size(); i++) {
            String feature = featureNames.get(i);
            if (AREA.equals(feature)) {
                features[i] = request.getArea();
            } else if (DAY.equals(feature)) {
                features[i] = request.getDay();
            } else if (MONTH.equals(feature)) {
                features[i] = request.getMonth();
            } else if (YEAR.equals(feature)) {
                features[i] = request.getYear();
            } else {
                features[i] = feature.equals(districtFeature) ? 1.0 : 0.0;
            }
        }
        return features;
    }

    private void fitMinMax(double[][] x) {
        int featureCount = x[0].length;
        minValues = new double[featureCount];
        maxValues = new double[featureCount];
        for (int j = 0; j < featureCount; j++) {
            minValues[j] = Double.POSITIVE_INFINITY;
            maxValues[j] = Double.NEGATIVE_INFINITY;
            for (double[] row : x) {
                minValues[j] = Math.min(minValues[j], row[j]);
                maxValues[j] = Math.max(maxValues[j], row[j]);
            }
        }
    }

    private double[][] scale(double[][] x) {
        double[][] scaled = new double[x.length][x[0].length];
        for (int i = 0; i < x.length; i++) {
            scaled[i] = scaleOne(x[i]);
        }
        return scaled;
    }

    private double[] scaleOne(double[] row) {
        double[] scaled = new double[row.length];
        for (int j = 0; j < row.length; j++) {
            double range = maxValues[j] - minValues[j];
            scaled[j] = range == 0.0 ? 0.0 : (row[j] - minValues[j]) / range;
        }
        return scaled;
    }

    private void fitLinearRegression(double[][] x, double[] y) {
        int rows = x.length;
        int features = x[0].length;
        weights = new double[features];
        bias = averagePrice;
        double learningRate = 0.03;
        double l2 = 0.0005;

        for (int epoch = 0; epoch < 6000; epoch++) {
            double[] gradientWeights = new double[features];
            double gradientBias = 0.0;

            for (int i = 0; i < rows; i++) {
                double prediction = bias;
                for (int j = 0; j < features; j++) {
                    prediction += weights[j] * x[i][j];
                }
                double error = prediction - y[i];
                gradientBias += error;
                for (int j = 0; j < features; j++) {
                    gradientWeights[j] += error * x[i][j] + l2 * weights[j];
                }
            }

            bias -= learningRate * gradientBias / rows;
            for (int j = 0; j < features; j++) {
                weights[j] -= learningRate * gradientWeights[j] / rows;
            }
        }
    }

    private double calculateRmse(double[][] x, double[] y) {
        double total = 0.0;
        for (int i = 0; i < x.length; i++) {
            double prediction = bias;
            for (int j = 0; j < weights.length; j++) {
                prediction += weights[j] * x[i][j];
            }
            total += Math.pow(prediction - y[i], 2);
        }
        return Math.sqrt(total / x.length);
    }

    private List<Map<String, String>> readCsv(Path path) throws IOException {
        List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
        if (lines.isEmpty()) {
            return List.of();
        }

        String headerLine = stripBom(lines.get(0));
        List<String> headers = parseCsvLine(headerLine);
        List<Map<String, String>> rows = new ArrayList<>();

        for (int i = 1; i < lines.size(); i++) {
            if (lines.get(i).isBlank()) {
                continue;
            }
            List<String> values = parseCsvLine(lines.get(i));
            Map<String, String> row = new LinkedHashMap<>();
            for (int j = 0; j < headers.size(); j++) {
                row.put(headers.get(j), j < values.size() ? values.get(j) : "");
            }
            rows.add(row);
        }
        return rows;
    }

    private List<String> parseCsvLine(String line) {
        List<String> values = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;

        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                if (inQuotes && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    current.append('"');
                    i++;
                } else {
                    inQuotes = !inQuotes;
                }
            } else if (c == ',' && !inQuotes) {
                values.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        values.add(current.toString());
        return values;
    }

    private String stripBom(String value) {
        return value != null && value.startsWith("\uFEFF") ? value.substring(1) : value;
    }

    private double parseDouble(String value) {
        if (value == null || value.isBlank()) {
            return 0.0;
        }
        return Double.parseDouble(value.trim());
    }

    private double mean(double[] values) {
        double sum = 0.0;
        for (double value : values) {
            sum += value;
        }
        return values.length == 0 ? 0.0 : sum / values.length;
    }

    private double min(double[] values) {
        double result = Double.POSITIVE_INFINITY;
        for (double value : values) {
            result = Math.min(result, value);
        }
        return values.length == 0 ? 0.0 : result;
    }

    private double max(double[] values) {
        double result = Double.NEGATIVE_INFINITY;
        for (double value : values) {
            result = Math.max(result, value);
        }
        return values.length == 0 ? 0.0 : result;
    }

    private double averageColumn(double[][] x, int columnIndex) {
        if (columnIndex < 0) {
            return 0.0;
        }
        double sum = 0.0;
        for (double[] row : x) {
            sum += row[columnIndex];
        }
        return x.length == 0 ? 0.0 : sum / x.length;
    }

    private double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private String normalizeLabel(String value) {
        String normalized = Normalizer.normalize(value == null ? "" : value, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .replace("quan ", "")
                .replace("huyen ", "")
                .replaceAll("[^a-z0-9]+", " ")
                .trim();
        return normalized;
    }
}
