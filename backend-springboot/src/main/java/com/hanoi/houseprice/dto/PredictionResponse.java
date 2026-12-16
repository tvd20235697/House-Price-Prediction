package com.hanoi.houseprice.dto;

public class PredictionResponse {
    private final double predictedPriceMillion;
    private final double lowerBoundMillion;
    private final double upperBoundMillion;
    private final String unit;
    private final String modelName;
    private final int trainingRows;

    public PredictionResponse(
            double predictedPriceMillion,
            double lowerBoundMillion,
            double upperBoundMillion,
            String unit,
            String modelName,
            int trainingRows
    ) {
        this.predictedPriceMillion = predictedPriceMillion;
        this.lowerBoundMillion = lowerBoundMillion;
        this.upperBoundMillion = upperBoundMillion;
        this.unit = unit;
        this.modelName = modelName;
        this.trainingRows = trainingRows;
    }

    public double getPredictedPriceMillion() {
        return predictedPriceMillion;
    }

    public double getLowerBoundMillion() {
        return lowerBoundMillion;
    }

    public double getUpperBoundMillion() {
        return upperBoundMillion;
    }

    public String getUnit() {
        return unit;
    }

    public String getModelName() {
        return modelName;
    }

    public int getTrainingRows() {
        return trainingRows;
    }
}
