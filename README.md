# MR-Fit 2.0

Multimodal sensor fusion, edge kinematics, and biomechanical analysis for resistance training.

MR-Fit 2.0 pairs a smartphone camera running on-device 2D/3D pose estimation (30 FPS) with a single barbell- or sacrum-mounted 6-axis IMU streaming gravity-compensated linear acceleration and orientation quaternions over BLE 5.0 (100 Hz).

Scope is restricted to four compound exercises: **Barbell Back Squat**, **Conventional Deadlift**, **Flat Barbell Bench Press**, and **Bodyweight Push-Up**.

---

## System Architecture

1. **Wearable IMU Node (`firmware/esp32_imu/`, `hardware/`)**
   - **MCU & Sensor:** ESP32-S3 Mini (ESP32-WROOM fallback) + Bosch BMI270 6-axis IMU (MPU-6050 week-1 fallback) behind a compile-time `ImuDriver` abstraction.
   - **Dual-Core FreeRTOS:** Core 1 runs a hardware-timed 100 Hz loop (`esp_timer_create`, 10,000 us) with onboard Madgwick AHRS ($\beta = 0.041$) and world-frame $1g$ gravity subtraction. Core 0 handles NimBLE 5.0 GATT notifications (`+9 dBm`, Mode 1 Level 3 AES-128 passkey bonding) and non-blocking haptic/sleep commands.
   - **20-Byte Binary BLE Contract:** Fixed little-endian `BleImuPacket` (`timestamp_ms`, Q14 quaternion, dynamic accel in $\text{mm/s}^2$, `battery_pct`, `status_flags` for 3-tap sync and $>2.0\text{ s}$ stationary dwell) buffered in a 512-packet SRAM circular queue.
   - **Mechanics:** Parametric PETG / SLA Tough Resin 50 mm quick-lock barbell clamp (with 2 mm silicone lining and N52 magnets), L5-S1 sacral belt clip, and electronics pod (`hardware/cad/*.scad`).

2. **Mobile Edge Vision & App (Android / Kotlin — Planned)**
   - **Vision Pipeline (`/mobile/vision/`, `/ai/vision_export/`):** CameraX (`YUV_420_888`, zero persistent video storage) + RTMPose-s (SimCC, INT8/FP16 via ONNX Runtime Mobile NNAPI/QNN) + Adaptive One-Euro temporal filter + pre-set framing validator.
   - **Platform & Storage (`/mobile/app/`):** Jetpack Compose 7-phase workout flow, BLE `ForegroundService` with `ArrayBlockingQueue`, and encrypted local Room + SQLCipher storage.

3. **Biomechanics, Multimodal Fusion & Backend**
   - **Deterministic Kinematics (`/ai/biomechanics/`):** 3-tap cross-modal clock alignment, cubic spline resampling ($T = 64$ frames / $2.13\text{ s}$), analytical joint angles, ZUPT-anchored concentric Mean Propulsive Velocity (MPV) & Velocity Loss (%VL), Movement Quality Score (MQS), and Mahalanobis anthropometric anomaly scoring.
   - **Fusion Network (`/ai/fusion_model/`):** ST-GCN (vision) + 1D-TCN (inertial) with Cross-Modal Multi-Head Attention for occlusion resilience and 6-mode fault classification.
   - **Server Tier (`/database/`, `/smart-tracker/`, `/ai/`):** Local Ubuntu workstation (i3-8100 / GTX 1050 Ti 4 GB VRAM) running FastAPI, PostgreSQL + TimescaleDB hypertables, and a Pydantic-constrained post-set coaching translator (`DeepSeek-R1-Distill-1.5B` Q4_K_M, queued strictly after ST-GCN inference — no free-form conversational chatbot).

---

## Repository Status

| Path | Contents & Status |
| :--- | :--- |
| `firmware/esp32_imu/` | **Implemented (compiles on 4 PlatformIO targets; bench tests pending hardware).** Dual-core FreeRTOS + NimBLE + Madgwick + BMI270/MPU-6050 firmware. |
| `firmware/tools/` | **Implemented.** `mock_ble_packet_generator.py` (100 Hz binary streamer/decoder), `test_ring_buffer.cpp`, and `BENCH_TEST_PROTOCOL.md`. |
| `hardware/` | **Implemented (docs & parametric CAD).** `BOM.md`, `SCHEMATICS.md`, `MECHANICAL_CLAMP_SPECS.md`, and `cad/*.scad` (STLs pending coupon print). |
| `memory-bank/` | Engineering context, system patterns, and milestone ledger. |
| `Roles.txt` | Per-engineer role briefings and shared BLE GATT / schema contracts. |
| `MR-Fit 2.0 Technical Architecture.pdf` | Full system architecture, evaluation metrics, and 16-week roadmap. |
| `frontend/`, `open-wearables/` | Legacy MR-Fit 1.0 prototype files (deprecated; not part of the 2.0 edge pipeline). |
| `mobile/`, `ai/fusion_model/`, `ai/biomechanics/` | Planned directories for Engineers 1, 3, and 4 (not yet pushed to `main`). |

---

## Quick Start (Firmware & Mock Telemetry)

### Build Firmware (PlatformIO)

Requires Python 3.10+ and PlatformIO (`pip install platformio`).

```bash
cd firmware/esp32_imu
python -m platformio run -e esp32-s3-bmi270
# Available targets: esp32-s3-bmi270, esp32-s3-mpu6050, esp32-wroom-bmi270, esp32-wroom-mpu6050
```

### Generate / Decode Synthetic 100 Hz BLE Packets

Unblocks Android BLE and fusion pipeline testing without physical hardware:

```bash
cd firmware/tools
python mock_ble_packet_generator.py --export sample_squat_100hz.bin --duration 10
python mock_ble_packet_generator.py --decode sample_squat_100hz.bin
```

---

## Team

| Role | Owner | Owned Scope |
| :--- | :--- | :--- |
| Engineer 1 — Computer Vision & Mobile Edge Inference | Yousef | `/mobile/vision/`, `/ai/vision_export/` |
| Engineer 2 — Embedded Systems, BLE Firmware & Hardware | Zyad | `/firmware/esp32_imu/`, `/firmware/tools/`, `/hardware/` |
| Engineer 3 — Multimodal Deep Learning & Biomechanics | Islam | `/smart-tracker/`, `/ai/fusion_model/`, `/ai/biomechanics/`, `/dataset/` |
| Engineer 4 — Mobile Platform, TimescaleDB & Backend | Yahya | `/mobile/app/`, `/database/`, `/ai/coach.py` |

## License

MR-Fit team, and MU
