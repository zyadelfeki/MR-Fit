# MR-Fit 2.0 Hardware Bill of Materials (BOM)

## Cairo Procurement Benchmark (Bab El-Louk Target: ~1,080 EGP)

Benchmarked against Cairo electronics retailers (Ram Electronics, Future Electronics Egypt, Maker Select, U-Electronic):

| Subsystem | Component & Technical Spec | Recommended Production Tier | Week-1 MVP Fallback | Cairo Price (EGP) | Global Equivalent (USD) | Primary Cairo Supplier |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **Compute Core** | ESP32-S3-WROOM-1 Mini (Dual-Core 240 MHz, BLE 5.0, 512KB SRAM, 8MB Flash) | ESP32-S3 Mini | ESP32-WROOM-32D | 240 EGP | $5.00 | Ram / Future Electronics |
| **Inertial Sensor** | Bosch BMI270 6-Axis IMU (160 $\mu g/\sqrt{\text{Hz}}$ noise density, hardware anti-aliasing DLPF) | Bosch BMI270 Breakout | InvenSense MPU-6050 | 280 EGP | $5.80 | U-Electronic / Maker Select |
| **Power Management** | TP4056 Type-C Lithium Charger **with DW01A + FS8205A Protection** (separate `OUT+/OUT-` pads) | TP4056 Type-C + DW01A | TP4056 Micro-USB + DW01A | 35 EGP | $0.75 | Bab El-Louk Market |
| **Energy Storage** | 3.7V 650 mAh Rechargeable LiPo Battery Pack (JST-PH 2.0 connector) | 650 mAh LiPo (> 4h target) | 350 mAh LiPo Cell | 160 EGP | $3.30 | Ram Electronics |
| **Haptic Actuator** | 1027 Coin Flat ERM Vibration Motor (3V, 80mA) + 2N2222 + 1N4007 (or 1N4148/Schottky) + 1kΩ + 47–100µF bulk cap | Coin ERM Circuit | None (Buzzer) | 45 EGP | $0.95 | Bab El-Louk Passives |
| **Physical Enclosure** | Custom 3D Printed Water-Resistant Case (PETG / SLA Tough Resin) | SLA Tough Resin Enclosure | FDM PETG Box (no PLA) | 120 EGP | $2.50 | Campus 3D FabLab |
| **Barbell Mount** | Quick-Lock 50mm Sleeve Clamp + Neodymium Magnets ($10 \times 3$ mm) + 2mm Silicone Grip | Quick-Lock Magnetic Clamp | Velcro Strap | 90 EGP | $1.90 | Bab El-Louk Hardware |
| **PCB, LDO & Passives** | Custom 2-Layer SMD PCB + `AP2112K-3.3` LDO (standalone PCB; dev board uses onboard LDO) + 0.1µF/10µF caps + Slide Switch | Custom 2-Layer PCB + AP2112K-3.3 | Breadboard Wires | 110 EGP | $2.30 | Local PCB Fab / JLCPCB |
| **TOTAL BOM** | **Complete Wearable Barbell Node** | **Production Tier** | **MVP: 430 EGP** | **~1,080 EGP** | **~$22.50 USD** | **Bab El-Louk Cairo** |

---

## Component Selection Engineering Rationale

1. **Bosch BMI270 vs. MPU-6050:**
   - The MPU-6050 suffers from severe thermal gyroscope drift ($0.05^\circ/\text{s}/^\circ\text{C}$) and high noise density ($400\mu g/\sqrt{\text{Hz}}$). 
   - The BMI270 features an integrated anti-aliasing filter, draws only $685\mu\text{A}$ in high-performance mode, and has a noise density of $160\mu g/\sqrt{\text{Hz}}$, making it mathematically superior for double-integration velocity calculation ($\int a dt$).
2. **LiPo Battery Safety & Power Budget:**
   - **Theoretical estimate (unmeasured):** Assuming ~85 mA average draw with BLE active + ~1 mA IMU, a 650 mAh cell calculates to ~6.5–7.5 hours; **actual runtime is not yet measured**. The PDF design target is **> 4 hours continuous runtime**, which will be verified by bench current-draw measurements (active vs. `0x04` sleep) in Phase 4.
   - The DW01A protection IC cuts discharge around 2.4V–3.0V (depending on variant), preventing over-discharge cell damage.
