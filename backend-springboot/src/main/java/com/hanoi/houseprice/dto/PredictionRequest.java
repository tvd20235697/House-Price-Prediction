package com.hanoi.houseprice.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

public class PredictionRequest {
    @Min(5)
    @Max(500)
    private double area;

    @NotBlank
    private String district;

    @Min(1)
    @Max(31)
    private int day = 5;

    @Min(1)
    @Max(12)
    private int month = 5;

    @Min(2015)
    @Max(2030)
    private int year = 2026;

    public double getArea() {
        return area;
    }

    public void setArea(double area) {
        this.area = area;
    }

    public String getDistrict() {
        return district;
    }

    public void setDistrict(String district) {
        this.district = district;
    }

    public int getDay() {
        return day;
    }

    public void setDay(int day) {
        this.day = day;
    }

    public int getMonth() {
        return month;
    }

    public void setMonth(int month) {
        this.month = month;
    }

    public int getYear() {
        return year;
    }

    public void setYear(int year) {
        this.year = year;
    }
}
