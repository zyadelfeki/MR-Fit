#include "ImuDriver.h"
#include <Wire.h>
#include <Arduino.h>

#define MPU6050_ADDR         0x68
#define MPU6050_WHO_AM_I_REG 0x75
#define MPU6050_WHO_AM_I_VAL 0x68
#define BMI270_ADDR          BMI2_I2C_PRIM_ADDR // 0x68 (SDO low); secondary is 0x69

// Scaling Constants
#define ACCEL_SCALE_8G       (8.0f * 9.80665f / 32768.0f)
#define GYRO_SCALE_1000DPS   (1000.0f * (float)M_PI / (180.0f * 32768.0f))
#define DEG_TO_RAD_F         ((float)M_PI / 180.0f)

ImuDriver::ImuDriver() {}

bool ImuDriver::init() {
    Wire.begin(PIN_I2C_SDA, PIN_I2C_SCL, I2C_FREQUENCY_HZ);
    delay(50);

#if USE_BMI270
    return initBmi270();
#else
    return initMpu6050();
#endif
}

bool ImuDriver::initMpu6050() {
    // Verify WHO_AM_I register (0x75 == 0x68) before assuming sensor is present
    Wire.beginTransmission(MPU6050_ADDR);
    Wire.write(MPU6050_WHO_AM_I_REG);
    if (Wire.endTransmission(false) != 0) {
        Serial.println("[ImuDriver] MPU-6050 I2C NACK on WHO_AM_I");
        return false;
    }
    if (Wire.requestFrom((uint8_t)MPU6050_ADDR, (uint8_t)1) != 1) {
        Serial.println("[ImuDriver] MPU-6050 failed to read WHO_AM_I");
        return false;
    }
    uint8_t whoAmI = Wire.read();
    if (whoAmI != MPU6050_WHO_AM_I_VAL) {
        Serial.printf("[ImuDriver] MPU-6050 WHO_AM_I mismatch: 0x%02X (expected 0x68)\n", whoAmI);
        return false;
    }

    // Wake up MPU-6050 (clear SLEEP bit in PWR_MGMT_1)
    Wire.beginTransmission(MPU6050_ADDR);
    Wire.write(0x6B); // PWR_MGMT_1
    Wire.write(0x01); // Clock source: PLL with X axis gyroscope
    if (Wire.endTransmission() != 0) return false;

    // Set sample rate divider (1 kHz / (1 + 9) = 100 Hz ODR)
    Wire.beginTransmission(MPU6050_ADDR);
    Wire.write(0x19); // SMPLRT_DIV
    Wire.write(0x09);
    if (Wire.endTransmission() != 0) return false;

    // Set DLPF (Digital Low Pass Filter) to 42 Hz to prevent aliasing at 100 Hz
    Wire.beginTransmission(MPU6050_ADDR);
    Wire.write(0x1A); // CONFIG
    Wire.write(0x03); // DLPF_CFG = 3 (Bandwidth: Accel 44Hz, Gyro 42Hz)
    if (Wire.endTransmission() != 0) return false;

    // Set Gyroscope Full Scale Range to +/- 1000 deg/s
    Wire.beginTransmission(MPU6050_ADDR);
    Wire.write(0x1B); // GYRO_CONFIG
    Wire.write(0x10); // FS_SEL = 2 (+/- 1000 deg/s)
    if (Wire.endTransmission() != 0) return false;

    // Set Accelerometer Full Scale Range to +/- 8g
    Wire.beginTransmission(MPU6050_ADDR);
    Wire.write(0x1C); // ACCEL_CONFIG
    Wire.write(0x10); // AFS_SEL = 2 (+/- 8g)
    if (Wire.endTransmission() != 0) return false;

    return true;
}

bool ImuDriver::initBmi270() {
#if USE_BMI270
    // SparkFun BMI270 library wraps Bosch BMI270_SensorAPI:
    // 1. Verifies Chip ID (0x00 == 0x24)
    // 2. Soft-resets (0x7E = 0xB6) and clears ADV_PWR_SAVE (0x7C = 0x00)
    // 3. Burst-uploads Bosch's 8 KB config file in 32-byte chunks via INIT_ADDR_0/1 + INIT_DATA
    // 4. Triggers INIT_CTRL = 0x01 and verifies INTERNAL_STATUS (0x21) == 1
    int8_t err = bmi270.beginI2C(BMI270_ADDR, Wire);
    if (err != BMI2_OK) {
        Serial.printf("[ImuDriver] BMI270 beginI2C failed with code: %d\n", err);
        return false;
    }

    // Configure 100 Hz ODR, +/- 8g accel, +/- 1000 dps gyro, NORMAL BWP (~40.5 Hz accel / ~39.9 Hz gyro)
    bmi2_sens_config configs[2];
    configs[0].type = BMI2_ACCEL;
    configs[0].cfg.acc.odr = BMI2_ACC_ODR_100HZ;
    configs[0].cfg.acc.range = BMI2_ACC_RANGE_8G;
    configs[0].cfg.acc.bwp = BMI2_ACC_NORMAL_AVG4;
    configs[0].cfg.acc.filter_perf = BMI2_PERF_OPT_MODE;

    configs[1].type = BMI2_GYRO;
    configs[1].cfg.gyr.odr = BMI2_GYR_ODR_100HZ;
    configs[1].cfg.gyr.range = BMI2_GYR_RANGE_1000;
    configs[1].cfg.gyr.bwp = BMI2_GYR_NORMAL_MODE;
    configs[1].cfg.gyr.noise_perf = BMI2_POWER_OPT_MODE;
    configs[1].cfg.gyr.filter_perf = BMI2_PERF_OPT_MODE;

    err = bmi270.setConfigs(configs, 2);
    if (err != BMI2_OK) {
        Serial.printf("[ImuDriver] BMI270 setConfigs failed with code: %d\n", err);
        return false;
    }

    return true;
#else
    return false;
#endif
}

void ImuDriver::calibrateGyro(uint16_t sampleCount) {
    gyroBiasX = 0.0f;
    gyroBiasY = 0.0f;
    gyroBiasZ = 0.0f;

    float sumGx = 0.0f, sumGy = 0.0f, sumGz = 0.0f;
    int validSamples = 0;

    for (uint16_t i = 0; i < sampleCount; ++i) {
        float ax, ay, az, gx, gy, gz;
        if (readSensor(ax, ay, az, gx, gy, gz)) {
            sumGx += gx;
            sumGy += gy;
            sumGz += gz;
            validSamples++;
        }
        delay(10);
    }

    if (validSamples > 0) {
        gyroBiasX = sumGx / validSamples;
        gyroBiasY = sumGy / validSamples;
        gyroBiasZ = sumGz / validSamples;
    }
}

bool ImuDriver::readMpu6050(int16_t* rawAccel, int16_t* rawGyro) {
    Wire.beginTransmission(MPU6050_ADDR);
    Wire.write(0x3B); // ACCEL_XOUT_H
    if (Wire.endTransmission(false) != 0) return false;

    if (Wire.requestFrom((uint8_t)MPU6050_ADDR, (uint8_t)14) != 14) return false;

    rawAccel[0] = (int16_t)((Wire.read() << 8) | Wire.read());
    rawAccel[1] = (int16_t)((Wire.read() << 8) | Wire.read());
    rawAccel[2] = (int16_t)((Wire.read() << 8) | Wire.read());
    Wire.read(); Wire.read(); // Skip temperature
    rawGyro[0]  = (int16_t)((Wire.read() << 8) | Wire.read());
    rawGyro[1]  = (int16_t)((Wire.read() << 8) | Wire.read());
    rawGyro[2]  = (int16_t)((Wire.read() << 8) | Wire.read());
    return true;
}

bool ImuDriver::readSensor(float& ax, float& ay, float& az, float& gx, float& gy, float& gz) {
#if USE_BMI270
    if (bmi270.getSensorData() != BMI2_OK) return false;

    ax = bmi270.data.accelX * 9.80665f;
    ay = bmi270.data.accelY * 9.80665f;
    az = bmi270.data.accelZ * 9.80665f;

    gx = (bmi270.data.gyroX * DEG_TO_RAD_F) - gyroBiasX;
    gy = (bmi270.data.gyroY * DEG_TO_RAD_F) - gyroBiasY;
    gz = (bmi270.data.gyroZ * DEG_TO_RAD_F) - gyroBiasZ;
    return true;
#else
    int16_t rawA[3], rawG[3];
    if (!readMpu6050(rawA, rawG)) return false;

    ax = (float)rawA[0] * ACCEL_SCALE_8G;
    ay = (float)rawA[1] * ACCEL_SCALE_8G;
    az = (float)rawA[2] * ACCEL_SCALE_8G;

    gx = ((float)rawG[0] * GYRO_SCALE_1000DPS) - gyroBiasX;
    gy = ((float)rawG[1] * GYRO_SCALE_1000DPS) - gyroBiasY;
    gz = ((float)rawG[2] * GYRO_SCALE_1000DPS) - gyroBiasZ;
    return true;
#endif
}

bool ImuDriver::checkThreeTap(float az_raw, uint32_t now_ms) {
    if (now_ms < tapActiveUntilMs) {
        return true;
    }

    float az_g = fabsf(az_raw) / 9.80665f;
    if (az_g > TAP_THRESHOLD_G) {
        if (now_ms - lastTapMs > TAP_MIN_INTERVAL_MS) {
            if (tapCount == 0 || (now_ms - firstTapMs > TAP_WINDOW_MS)) {
                tapCount = 1;
                firstTapMs = now_ms;
            } else {
                tapCount++;
            }
            lastTapMs = now_ms;

            if (tapCount >= 3) {
                tapCount = 0;
                tapActiveUntilMs = now_ms + 1000; // Hold flag high for 1.0 second so Android catches it
                return true;
            }
        }
    }
    return false;
}

bool ImuDriver::checkStationaryDwell(float ax, float ay, float az, uint32_t now_ms) {
    float mag = sqrtf(ax * ax + ay * ay + az * az);
    float diff = fabsf(mag - 9.80665f);
    // Simple low-pass filter on variance
    movingVariance = 0.95f * movingVariance + 0.05f * diff;
    if (movingVariance < 0.25f) {
        if (!isDwelling) {
            isDwelling = true;
            dwellStartMs = now_ms;
        }
        return (now_ms - dwellStartMs) >= 2000; // Enforce > 2.0s continuous dwell
    } else {
        isDwelling = false;
        dwellStartMs = 0;
        return false;
    }
}

void ImuDriver::setLowPowerMode(bool enable) {
#if USE_BMI270
    uint8_t features[] = {BMI2_ACCEL, BMI2_GYRO};
    if (enable) {
        bmi270.disableFeatures(features, 2);
        bmi270.enableAdvancedPowerSave(true);
    } else {
        bmi270.enableAdvancedPowerSave(false);
        bmi270.enableFeatures(features, 2);
    }
#else
    Wire.beginTransmission(MPU6050_ADDR);
    Wire.write(0x6B); // PWR_MGMT_1
    Wire.write(enable ? 0x40 : 0x01); // 0x40 = SLEEP bit set, 0x01 = PLL with X gyro
    Wire.endTransmission();
#endif
}
