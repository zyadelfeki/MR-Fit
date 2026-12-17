# Active Context: MR-Fit 2.0 (Engineer 2 Work Focus)

## Current Operational State
- **Active Role:** Engineer 2 — Embedded Systems, BLE Firmware & Hardware Mechanics Lead.
- **Verified Software & Docs:**
  - Step 0 contract alignment committed (`Roles.txt`, `hardware/BOM.md`, `hardware/MECHANICAL_CLAMP_SPECS.md`).
  - Phase 1 firmware compiled across all 4 PlatformIO environments (`esp32-s3-bmi270`, `esp32-s3-mpu6050`, `esp32-wroom-bmi270`, `esp32-wroom-mpu6050`).
  - Host unit test (`firmware/tools/test_ring_buffer.cpp`) and `mock_ble_packet_generator.py --decode` passed.
  - Phase 2 schematic/BOM fixes (`AP2112K-3.3`, motor bulk cap, DW01A, unmeasured runtime note) and Phase 3 parametric OpenSCAD files (`hardware/cad/*.scad`) committed.
- **Pending Physical Verification:** No physical hardware procured or bench-tested yet; STLs not exported/verified until test ring coupon is printed.

## Immediate Next Actions
1. **Engineer 4 Agreement:** Confirm proposed `0002` (IMU Data) and `0003` (Command) 128-bit UUIDs and `0x05` Wake opcode with Yahya.
2. **Physical Hardware Procurement in Cairo (Bab El-Louk):**
   - Procure ESP32-S3 Mini, Bosch BMI270 breakout (+ MPU-6050 backup), TP4056 Type-C (DW01A-protected), 650 mAh LiPo, 1027 coin motor, 2N2222, 1N4007, 47–100µF cap, and N52 neodymium magnets (~1,080 EGP).
3. **Phase 4 Bench Verification & Coupon Print:**
   - Execute `firmware/tools/BENCH_TEST_PROTOCOL.md` and print a 50mm clamp test ring before exporting final STLs.
