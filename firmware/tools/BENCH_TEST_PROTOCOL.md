# MR-Fit 2.0 — Phase 4 Hardware Bench Test Protocol

Execute once physical components (ESP32-S3 Mini, Bosch BMI270 / MPU-6050, 1027 ERM motor, 2N2222, TP4056 + DW01A, 650 mAh LiPo) are procured and wired on the bench. Record real measurements in `memory-bank/progress.md` **only after each test passes**.

1. **IMU Timing & Jitter (100 Hz):**
   - Log `timestamp_ms` deltas over 60 seconds (`6,000` samples).
   - **Pass Criteria:** Mean delta `10.00 ms ± 0.05 ms`, max single-sample jitter `< ±2.0 ms`.
2. **Stationary Rest & Gravity Subtraction:**
   - Place pod flat on bench for 60 seconds.
   - **Pass Criteria:** `az_dyn` mean within `±0.05 m/s²`, standard deviation `< 0.08 m/s²`.
   - Confirm `status_flags & 0x02` (dwell) stays `0` for the first `2.0 s` and asserts `1` after `200` consecutive stationary samples.
3. **3-Tap Calibration Spike:**
   - Deliver 3 vertical taps `> 2.5 g` within `3.0 s` in mounted clamp orientation.
   - **Pass Criteria:** `status_flags & 0x01` asserts on tap 3; normal walking/racking motion does not trigger false positives.
4. **BLE 10-Minute Stream & Reconnect Catch-Up:**
   - Stream at 100 Hz for 10 minutes (`60,000` packets) to a mock/Android BLE client; log packet loss %.
   - Disconnect BLE for 3 seconds mid-stream, reconnect, and verify buffered packets replay in monotonic `timestamp_ms` order.
5. **BLE Security (Mode 1 Level 3):**
   - Attempt to subscribe to `4d524649-5432-0002-...` and write `4d524649-5432-0003-...` from an unbonded client.
   - **Pass Criteria:** Unbonded client is refused; bonded client succeeds after one-time passkey entry (`123456`).
6. **Non-Blocking Haptics (`0x01` / `0x02`):**
   - Write `0x01` (2x100ms ON / 80ms OFF) and `0x02` (450ms ON).
   - **Pass Criteria:** Motor actuates with expected pattern while 100 Hz BLE notifications continue with zero dropped ticks.
7. **Inter-Set Sleep & Power (`0x04` / `0x05`):**
   - Measure current draw with multimeter/USB power meter before `0x04` (active 100 Hz) and after `0x04` (timer stopped, IMU suspended).
   - Write `0x05` (or any valid command) and verify 100 Hz stream resumes immediately.
   - **Pass Criteria:** Verify battery runtime meets PDF `> 4 h` target on 650 mAh LiPo.
