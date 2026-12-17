#include <Arduino.h>
#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
#include <esp_timer.h>
#include <NimBLEDevice.h>

#include "Config.h"
#include "BleContract.h"
#include "ImuDriver.h"
#include "MadgwickAHRS.h"
#include "PacketRingBuffer.h"

// --- GLOBALS & HANDLES ---
static PacketRingBuffer<RING_BUFFER_PACKET_CAPACITY> s_packetRingBuffer;
static portMUX_TYPE s_ringMux = portMUX_INITIALIZER_UNLOCKED;
static esp_timer_handle_t s_sampleTimer = NULL;
static SemaphoreHandle_t s_sampleTriggerSem = NULL;
static QueueHandle_t s_hapticCmdQueue = NULL;
static volatile bool s_isSleeping = false;
static volatile uint32_t s_tickTimestampMs = 0;

static ImuDriver s_imu;
static MadgwickAHRS s_ahrs(IMU_SAMPLE_RATE_HZ, MADGWICK_BETA);

static NimBLEServer* s_pServer = nullptr;
static NimBLECharacteristic* s_pDataChar = nullptr;
static NimBLECharacteristic* s_pControlChar = nullptr;
static bool s_bleConnected = false;
static uint8_t s_rollingSeq = 0;

// Hardware Microsecond Timer Callback (Fires every 10,000 us = 100.0 Hz)
// Since dispatch_method is ESP_TIMER_TASK, this runs in timer task context: use xSemaphoreGive
// Capture timestamp_ms right at the timer tick before waking Task_ImuSample
static void onSampleTimer(void* arg) {
    if (!s_isSleeping && s_sampleTriggerSem != NULL) {
        s_tickTimestampMs = (uint32_t)(esp_timer_get_time() / 1000ULL);
        xSemaphoreGive(s_sampleTriggerSem);
    }
}

// Piecewise-linear LiPo voltage-to-percent curve using eFuse-calibrated analogReadMilliVolts()
// Accounts for 1:2 resistive voltage divider (100k / 100k): V_bat = 2 * V_adc
static uint8_t readBatteryPercent() {
    uint32_t adcMv = analogReadMilliVolts(PIN_BATTERY_ADC);
    float batMv = (float)adcMv * 2.0f;

    if (batMv >= 4200.0f) return 100;
    if (batMv <= 3400.0f) return 0;

    // Piecewise LiPo discharge curve (4.20V -> 100%, 4.05V -> 85%, 3.85V -> 55%, 3.70V -> 25%, 3.55V -> 8%, 3.40V -> 0%)
    if (batMv >= 4050.0f) return (uint8_t)(85.0f + (batMv - 4050.0f) * (15.0f / 150.0f));
    if (batMv >= 3850.0f) return (uint8_t)(55.0f + (batMv - 3850.0f) * (30.0f / 200.0f));
    if (batMv >= 3700.0f) return (uint8_t)(25.0f + (batMv - 3700.0f) * (30.0f / 150.0f));
    if (batMv >= 3550.0f) return (uint8_t)(8.0f  + (batMv - 3550.0f) * (17.0f / 150.0f));
    return (uint8_t)((batMv - 3400.0f) * (8.0f / 150.0f));
}

// Forward declarations for power states
void enterInterSetSleep();
void exitInterSetSleep();

// --- TASK: NON-BLOCKING HAPTIC & POWER MANAGEMENT (PINNED TO CORE 0) ---
void Task_HapticAndPower(void* pvParameters) {
    uint8_t cmd = 0;
    while (true) {
        if (xQueueReceive(s_hapticCmdQueue, &cmd, portMAX_DELAY) == pdTRUE) {
            switch (cmd) {
                case MRFIT_CMD_FAULT_BUZZ: // 0x01: Double buzz (2 x 100ms ON / 80ms OFF)
                    digitalWrite(PIN_HAPTIC_MOTOR, HIGH);
                    vTaskDelay(pdMS_TO_TICKS(100));
                    digitalWrite(PIN_HAPTIC_MOTOR, LOW);
                    vTaskDelay(pdMS_TO_TICKS(80));
                    digitalWrite(PIN_HAPTIC_MOTOR, HIGH);
                    vTaskDelay(pdMS_TO_TICKS(100));
                    digitalWrite(PIN_HAPTIC_MOTOR, LOW);
                    break;

                case MRFIT_CMD_FATIGUE_BUZZ: // 0x02: Long buzz (450ms ON)
                    digitalWrite(PIN_HAPTIC_MOTOR, HIGH);
                    vTaskDelay(pdMS_TO_TICKS(450));
                    digitalWrite(PIN_HAPTIC_MOTOR, LOW);
                    break;

                case MRFIT_CMD_INTERSET_SLEEP: // 0x04: Inter-set low-power sleep
                    enterInterSetSleep();
                    break;

                case MRFIT_CMD_WAKE_RESUME: // 0x05: Resume 100 Hz streaming
                    exitInterSetSleep();
                    break;

                default:
                    break;
            }
        }
    }
}

void enterInterSetSleep() {
    if (s_isSleeping) return;
    s_isSleeping = true;
    if (s_sampleTimer != NULL) {
        esp_timer_stop(s_sampleTimer);
    }
    s_imu.setLowPowerMode(true);
    digitalWrite(PIN_STATUS_LED, LOW);
    Serial.println("[MR-Fit] Entered 0x04 inter-set low-power sleep (timer stopped, IMU suspended).");
}

void exitInterSetSleep() {
    if (!s_isSleeping) return;
    s_imu.setLowPowerMode(false);
    if (s_sampleTimer != NULL) {
        esp_timer_start_periodic(s_sampleTimer, IMU_TIMER_INTERVAL_US);
    }
    s_isSleeping = false;
    if (s_bleConnected) {
        digitalWrite(PIN_STATUS_LED, HIGH);
    }
    Serial.println("[MR-Fit] Exited sleep: 100 Hz timer and IMU normal mode resumed.");
}

// --- BLE CALLBACKS ---
class ServerCallbacks : public NimBLEServerCallbacks {
    void onConnect(NimBLEServer* pServer) override {
        s_bleConnected = true;
        digitalWrite(PIN_STATUS_LED, HIGH);
    }
    void onDisconnect(NimBLEServer* pServer) override {
        s_bleConnected = false;
        digitalWrite(PIN_STATUS_LED, LOW);
        NimBLEDevice::startAdvertising();
    }
};

class ControlCharCallbacks : public NimBLECharacteristicCallbacks {
    void onWrite(NimBLECharacteristic* pCharacteristic) override {
        std::string rxVal = pCharacteristic->getValue();
        if (rxVal.length() >= 1) {
            uint8_t cmd = rxVal[0];
            // If sleeping and received any valid command other than sleep, wake up first
            if (s_isSleeping && cmd != MRFIT_CMD_INTERSET_SLEEP) {
                uint8_t wakeCmd = MRFIT_CMD_WAKE_RESUME;
                xQueueSend(s_hapticCmdQueue, &wakeCmd, 0);
            }
            // Enqueue command for non-blocking execution in dedicated task
            if (s_hapticCmdQueue != NULL) {
                xQueueSend(s_hapticCmdQueue, &cmd, 0);
            }
        }
    }
};

// --- TASK 1: IMU SAMPLING & MADGWICK AHRS (PINNED TO CORE 1) ---
void Task_ImuSample(void* pvParameters) {
    while (true) {
        // Wait for deterministic 100 Hz hardware timer trigger
        if (xSemaphoreTake(s_sampleTriggerSem, portMAX_DELAY) == pdTRUE) {
            uint32_t now_ms = s_tickTimestampMs;

            float ax, ay, az, gx, gy, gz;
            if (s_imu.readSensor(ax, ay, az, gx, gy, gz)) {
                // 1. Update Madgwick AHRS orientation quaternion
                s_ahrs.update(gx, gy, gz, ax, ay, az);

                // 2. Compute gravity-removed linear dynamic acceleration in world frame
                float ax_dyn, ay_dyn, az_dyn;
                s_ahrs.computeWorldDynamicAccel(ax, ay, az, ax_dyn, ay_dyn, az_dyn);

                // 3. Evaluate 3-Tap Sync (world-frame vertical dynamic accel) and Stationary Dwell (> 2.0s)
                bool tap = s_imu.checkThreeTap(az_dyn, now_ms);
                bool dwell = s_imu.checkStationaryDwell(ax, ay, az, now_ms);

                // 4. Sample calibrated battery percentage via ADC voltage divider
                uint8_t batteryPct = readBatteryPercent();

                // 5. Pack into strict 20-byte binary packet
                BleImuPacket packet;
                packet.timestamp_ms = now_ms;
                packet.quat_w = (int16_t)constrain((int)(s_ahrs.getQ0() * MRFIT_QUAT_SCALE), -32767, 32767);
                packet.quat_x = (int16_t)constrain((int)(s_ahrs.getQ1() * MRFIT_QUAT_SCALE), -32767, 32767);
                packet.quat_y = (int16_t)constrain((int)(s_ahrs.getQ2() * MRFIT_QUAT_SCALE), -32767, 32767);
                packet.quat_z = (int16_t)constrain((int)(s_ahrs.getQ3() * MRFIT_QUAT_SCALE), -32767, 32767);

                packet.accel_x_mms2 = (int16_t)constrain((int)(ax_dyn * MRFIT_ACCEL_SCALE), -32767, 32767);
                packet.accel_y_mms2 = (int16_t)constrain((int)(ay_dyn * MRFIT_ACCEL_SCALE), -32767, 32767);
                packet.accel_z_mms2 = (int16_t)constrain((int)(az_dyn * MRFIT_ACCEL_SCALE), -32767, 32767);

                packet.battery_pct = batteryPct;
                uint8_t flags = (s_rollingSeq & MRFIT_FLAG_SEQ_MASK) << MRFIT_FLAG_SEQ_SHIFT;
                if (tap)   flags |= MRFIT_FLAG_TAP_DETECTED;
                if (dwell) flags |= MRFIT_FLAG_STATIONARY_DWELL;
                packet.status_flags = flags;
                s_rollingSeq = (s_rollingSeq + 1) & 0x3F;

                // 6. Push to fixed 512-packet SRAM circular buffer (evicts oldest on overflow)
                taskENTER_CRITICAL(&s_ringMux);
                s_packetRingBuffer.push(packet);
                taskEXIT_CRITICAL(&s_ringMux);
            }
        }
    }
}

// --- TASK 2: BLE NOTIFICATION TRANSMIT (PINNED TO CORE 0) ---
void Task_BleTransmit(void* pvParameters) {
    BleImuPacket packet;
    while (true) {
        if (!s_bleConnected || s_pDataChar == nullptr) {
            // Do NOT pop packets while disconnected; retain up to 512 samples (5.12s) in SRAM
            vTaskDelay(pdMS_TO_TICKS(10));
            continue;
        }

        bool hasPacket = false;
        size_t backlog = 0;
        taskENTER_CRITICAL(&s_ringMux);
        hasPacket = s_packetRingBuffer.pop(packet);
        backlog = s_packetRingBuffer.size();
        taskEXIT_CRITICAL(&s_ringMux);

        if (hasPacket) {
            s_pDataChar->setValue((uint8_t*)&packet, sizeof(BleImuPacket));
            s_pDataChar->notify();
            // Throttle burst catch-up on reconnect to avoid saturating NimBLE mbuf pool
            if (backlog > 1) {
                vTaskDelay(pdMS_TO_TICKS(4));
            }
        } else {
            vTaskDelay(pdMS_TO_TICKS(2));
        }
    }
}

void setup() {
    pinMode(PIN_HAPTIC_MOTOR, OUTPUT);
    digitalWrite(PIN_HAPTIC_MOTOR, LOW);
    pinMode(PIN_STATUS_LED, OUTPUT);
    digitalWrite(PIN_STATUS_LED, LOW);
    pinMode(PIN_BATTERY_ADC, INPUT);

    // Initial brief buzz confirming hardware power-on
    digitalWrite(PIN_HAPTIC_MOTOR, HIGH);
    delay(80);
    digitalWrite(PIN_HAPTIC_MOTOR, LOW);

    // 1. Initialize IMU and calibrate zero-rate gyro offset
    Serial.begin(115200);
    delay(50);
    Serial.println("[MR-Fit] Booting firmware...");
    if (!s_imu.init()) {
        Serial.println("[MR-Fit] ERROR: IMU initialization failed!");
        // Rapid blink code if I2C bus fails
        while (true) {
            digitalWrite(PIN_STATUS_LED, !digitalRead(PIN_STATUS_LED));
            delay(100);
        }
    }
    s_imu.calibrateGyro(200);
    Serial.println("[MR-Fit] IMU initialized and calibrated.");

    // 2. Initialize NimBLE 5.0 Stack & Server
    NimBLEDevice::init("MR-Fit-IMU-01");
    NimBLEDevice::setPower(BLE_TX_POWER_LEVEL); // +9 dBm maximum RF boost

    // Configure Security: Mode 1 Level 3 (Authentication + Bonding + MITM passkey)
    // bond = true, mitm = true, sc (Secure Connections) = true
    NimBLEDevice::setSecurityAuth(true, true, true);
    NimBLEDevice::setSecurityIOCap(BLE_HS_IO_DISPLAY_ONLY);
    NimBLEDevice::setSecurityPasskey(BLE_STATIC_PASSKEY);
    NimBLEDevice::setSecurityInitKey(BLE_SM_PAIR_KEY_DIST_ENC | BLE_SM_PAIR_KEY_DIST_ID);
    NimBLEDevice::setSecurityRespKey(BLE_SM_PAIR_KEY_DIST_ENC | BLE_SM_PAIR_KEY_DIST_ID);

    s_pServer = NimBLEDevice::createServer();
    s_pServer->setCallbacks(new ServerCallbacks());

    NimBLEService* pService = s_pServer->createService(MRFIT_SERVICE_UUID);

    // IMU Data: Notify requires authenticated encryption to protect telemetry stream
    s_pDataChar = pService->createCharacteristic(
        MRFIT_CHAR_IMU_DATA_UUID,
        NIMBLE_PROPERTY::NOTIFY | NIMBLE_PROPERTY::READ_ENC | NIMBLE_PROPERTY::READ_AUTHEN
    );

    // Command: Write / Write-NR requires authenticated encryption
    s_pControlChar = pService->createCharacteristic(
        MRFIT_CHAR_CONTROL_UUID,
        NIMBLE_PROPERTY::WRITE_ENC | NIMBLE_PROPERTY::WRITE_AUTHEN
    );
    s_pControlChar->setCallbacks(new ControlCharCallbacks());

    pService->start();

    NimBLEAdvertising* pAdvertising = NimBLEDevice::getAdvertising();
    pAdvertising->addServiceUUID(MRFIT_SERVICE_UUID);
    pAdvertising->setScanResponse(true);
    pAdvertising->start();

    Serial.printf("[MR-Fit] BLE Advertising started.\n");
    Serial.printf("[MR-Fit]   Service UUID: %s\n", MRFIT_SERVICE_UUID);
    Serial.printf("[MR-Fit]   Data Char UUID: %s\n", MRFIT_CHAR_IMU_DATA_UUID);
    Serial.printf("[MR-Fit]   Control Char UUID: %s\n", MRFIT_CHAR_CONTROL_UUID);

    // 3. Create queues and synchronization primitives
    s_packetRingBuffer.clear();
    s_sampleTriggerSem = xSemaphoreCreateBinary();
    s_hapticCmdQueue = xQueueCreate(8, sizeof(uint8_t));

    // 4. Configure hardware microsecond timer (10,000 us = 100.0 Hz)
    const esp_timer_create_args_t timerArgs = {
        .callback = &onSampleTimer,
        .arg = NULL,
        .dispatch_method = ESP_TIMER_TASK,
        .name = "imu_100hz_timer"
    };
    esp_timer_create(&timerArgs, &s_sampleTimer);
    esp_timer_start_periodic(s_sampleTimer, IMU_TIMER_INTERVAL_US);

    // 5. Pin Tasks to dual cores
    xTaskCreatePinnedToCore(Task_ImuSample,       "ImuSampleTask",    4096, NULL, 5, NULL, 1); // Core 1 (DSP/Sensing)
    xTaskCreatePinnedToCore(Task_BleTransmit,     "BleTransTask",     4096, NULL, 4, NULL, 0); // Core 0 (Radio/BLE)
    xTaskCreatePinnedToCore(Task_HapticAndPower,  "HapticPowerTask",  2048, NULL, 3, NULL, 0); // Core 0 (Haptics/Power)
}

void loop() {
    // Zero-overhead loop — all work executed deterministically in FreeRTOS tasks
    vTaskDelay(pdMS_TO_TICKS(1000));
}
