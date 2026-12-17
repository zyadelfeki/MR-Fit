# Progress & Milestone Ledger: MR-Fit 2.0 (Embedded & Hardware)

## What Works (Compile & Host-Verified)
- [x] Shared BLE GATT & Command contract aligned in `Roles.txt` (`4d524649-5432-0001..0003-8000-00805f9b34fb`, `0x01`/`0x02`/`0x04`/`0x05`, 2s dwell, Mode 1 Level 3 pairing flow).
- [x] Strict 20-byte binary BLE GATT packet contract (`firmware/esp32_imu/include/BleContract.h`) with compile-time size assertion.
- [x] Day-1 mock BLE packet generator (`firmware/tools/mock_ble_packet_generator.py`) verified with `--decode` on `sample_squat_100hz.bin`.
- [x] Dual-core FreeRTOS C++ firmware compiles cleanly across all 4 PlatformIO targets (`esp32-s3-bmi270`, `esp32-s3-mpu6050`, `esp32-wroom-bmi270`, `esp32-wroom-mpu6050`).
- [x] Host C++ unit test (`firmware/tools/test_ring_buffer.cpp`) verified `PacketRingBuffer<512>` overflow eviction and 6-bit sequence wraparound.
- [x] Hardware documentation (`hardware/BOM.md`, `hardware/SCHEMATICS.md`, `hardware/MECHANICAL_CLAMP_SPECS.md`) and parametric OpenSCAD models (`hardware/cad/*.scad`).

## Pending Physical Hardware & Bench Verification (Unverified)
- [ ] Bab El-Louk component procurement (~1,080 EGP).
- [ ] Print 50mm test ring coupon and export/verify final `.stl` files.
- [ ] Bench verification per `firmware/tools/BENCH_TEST_PROTOCOL.md` (100 Hz jitter, `az_dyn` rest mean/std, 3-tap, 10-min BLE stream + reconnect burst, Mode 1 Level 3 security, non-blocking haptics, `0x04`/`0x05` current draw).
- [ ] Integration testing with Engineer 4's Android Foreground Service over live BLE.
