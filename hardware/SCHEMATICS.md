# MR-Fit 2.0 Hardware Schematics & Wiring Guide

## 1. System Pinout & Netlist

### ESP32-S3 Mini / ESP32-WROOM-32 Pin Connections
```
                     +------------------------+
                     |        ESP32-S3        |
                     |                        |
[BMI270/MPU-6050]    |                        |
  VCC (3.3V) <-------+ 3V3                    |
  GND        <-------+ GND                    |
  SDA        <-------+ GPIO 4  (WROOM: GPIO21)|
  SCL        <-------+ GPIO 5  (WROOM: GPIO22)|
                     |                        |
[HAPTIC MOTOR DRIVER]|                        |
  Gate Drive --------+ GPIO 6  (WROOM: GPIO19)|
                     |                        |
[BATTERY MONITOR]    |                        |
  Divider Midpoint --+ GPIO 1  (WROOM: GPIO34)|
                     |                        |
[STATUS LED]         |                        |
  Anode -------------+ GPIO 2  (Onboard LED)  |
                     +------------------------+
```

---

## 2. Subsystem Schematic Details

### A. Haptic Motor Drive Circuit (Inductive Load Protection & Rail Isolation)
The 1027 coin vibration motor draws up to 85 mA at 3.3V, exceeding the ESP32 GPIO 20 mA sink/source limit. It requires an NPN driver with a flyback diode to suppress inductive back-EMF spikes, plus local bulk decoupling to keep motor switching noise off the 3.3V I2C rail:

```
                +3.3V (VCC)
                  |
       +----------+----------+
       |                     |
    [47uF-100uF]         +-------+
    (Bulk Cap)           |       |
       |               [1N4007] [1027 Coin ERM Motor]
      GND           (Cathode)|   |
                         +-------+
                             |
                           Collector (C)
  ESP32 GPIO 6 --[ 1kΩ ]-- Base (B)  [2N2222 NPN]
                           Emitter (E)
                             |
                            GND
```
*Notes:*
- *Flyback Diode:* `1N4007` is kept per `Roles.txt` BOM specification; for faster reverse-recovery clamping on custom PCBs, a `1N4148` or Schottky diode (`1N5819` / `BAT54`) is recommended.
- *Rail Isolation:* Place the `47 µF – 100 µF` bulk capacitor directly across the motor's `+3.3V` and `GND` return, and route the motor `GND` separately from the IMU's I2C `GND` back to the LDO/battery star ground.

### B. Battery Voltage Divider ADC Circuit
To measure a single-cell LiPo battery (3.4V empty to 4.2V fully charged) safely via the ESP32 ADC (0 to 3.3V range), a 1:2 resistive divider is used:

```
  BAT+ (3.4V - 4.2V)
      |
    [100kΩ 1%]
      |
      +------> ESP32 GPIO 1 (ADC1_CH0 / WROOM: GPIO34)
      |        (Measured Voltage: 1.7V to 2.1V)
    [100kΩ 1%]
      |
     GND
```
*Note: A 0.1 µF ceramic capacitor placed across GPIO 1 and GND stabilizes high-frequency ADC switching noise.*

### C. Power Rail, LDO Selection & Decoupling
- **TP4056 Type-C Charger (DW01A-Protected):** Must use the 6-pin **TP4056 + DW01A + FS8205A** protection variant (with separate `B+/B-` battery pads and `OUT+/OUT-` load pads), connected via 2-pin JST-PH 2.0 to the 3.7V 650 mAh LiPo battery.
- **LDO Regulator (`AP2112K-3.3`):** Converts the 3.7V LiPo output (`3.4V–4.2V`) down to a low-noise `3.3V` rail.
  - *Why `AMS1117-3.3` is excluded:* The `AMS1117-3.3` has a `~1.1V` dropout voltage (`V_in >= 4.4V` required) and **cannot** regulate `3.3V` from a single-cell LiPo.
  - *`AP2112K-3.3` behavior:* `~250 mV` dropout at `600 mA` (`3.55V` threshold); below `3.55V` near the bottom of the LiPo discharge curve, output sags slightly (`~3.15V–3.25V`), which remains within ESP32-S3 (`3.0V–3.6V`) and BMI270 (`1.71V–3.6V`) operating limits.
  - *Dev-Board Note:* On Week-1 breadboard builds using an ESP32-S3-DevKitC-1 or ESP32-WROOM dev board, the dev board's onboard LDO supplies the `3.3V` rail; a standalone `AP2112K-3.3` is only required on the custom 2-layer PCB.
- **Decoupling Capacitors:**
  - `10 µF` 16V ceramic/tantalum capacitor across LDO output.
  - `0.1 µF` 0603 ceramic capacitor located `< 3 mm` from BMI270 `VDD` / `VDDIO` pins.
