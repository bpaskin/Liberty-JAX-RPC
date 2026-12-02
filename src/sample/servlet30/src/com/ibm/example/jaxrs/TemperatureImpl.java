package com.ibm.example.jaxrs;

public final class TemperatureImpl implements Temperature {
    @Override
    public double fahrenheit(double celsius) {
        return celsius * 9.0 / 5.0 + 32.0;
    }
}
