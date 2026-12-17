#pragma once

#include <stdint.h>
#include "Config.h"

#if USE_BMI270
#include "SparkFun_BMI270_Arduino_Library.h"
#endif

class ImuDriver {
public:
    ImuDriver();

    // Initialize the physical sensor (BMI270 or MPU-6050) over Wire (I2C)
    bool init();

    // Perform stationary zero-rate gyro calibration (samples 200 frames / 2.0s)
    void calibrateGyro(uint16_t sampleCount = 200);

    // Read calibrated 6-axis measurements in SI units
    // Accel in m/s^2, Gyro in rad/s
    bool readSensor(float& ax, float& ay, float& az, float& gx, float& gy, float& gz);

    // Detect 3 vertical taps (> 2.5g) within a 3-second window
    bool checkThreeTap(float az_raw, uint32_t now_ms);

    // Evaluate stationary dwell / racked status (> 2.0s continuous zero-motion)
    bool checkStationaryDwell(float ax, float ay, float az, uint32_t now_ms);

    // Put IMU into low-power / suspend mode
    void setLowPowerMode(bool enable);

private:
    float gyroBiasX = 0.0f;
    float gyroBiasY = 0.0f;
    float gyroBiasZ = 0.0f;

    // 3-Tap state tracking
    uint8_t tapCount = 0;
    uint32_t firstTapMs = 0;
    uint32_t lastTapMs = 0;
    uint32_t tapActiveUntilMs = 0;

    // Stationary dwell filter (enforces > 2.0s continuous zero-motion)
    float movingVariance = 0.0f;
    uint32_t dwellStartMs = 0;
    bool isDwelling = false;

#if USE_BMI270
    BMI270 bmi270;
#endif

    bool initMpu6050();
    bool initBmi270();
    bool readMpu6050(int16_t* rawAccel, int16_t* rawGyro);
};
