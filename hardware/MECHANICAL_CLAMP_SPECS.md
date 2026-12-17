# MR-Fit 2.0 Mechanical Specs: Barbell Clamp & Sacral Clip

## 1. Design Objectives & Defense Against Slippage
During explosive resistance training (especially dynamic deadlifts, cleans, and squat turnaround stick points), sudden floor impact or bar vibration can cause sensor rotation.
- **The Slippage Trap:** If the IMU twists around the barbell sleeve by even $10^\circ$, horizontal acceleration bleeds into the vertical lift axis, causing velocity integration divergence ($\int a dt$).
- **The Solution:** A dual-retention mechanism combining mechanical clamp tension, high-friction silicone dampening, and rare-earth neodymium magnetic anchoring.

---

## 2. Quick-Lock 50mm Barbell Sleeve Clamp (Olympic Standard)

```
        +----------------------------------------+
        |        Quick-Lock Cam Lever Clamp      |
        |                                        |
        |        /======================\        |
        |       /   Silicone 2mm Tape    \       |
        |      |                          |      |
        |      |   Standard 50mm Olympic  |      |
        |      |       Barbell Sleeve     |      |
        |      |                          |      |
        |       \   N52 Neodymium Magnets/       |
        |        \======================/        |
        |                                        |
        |    [Sealed IP54 ESP32/BMI270 Pod]      |
        +----------------------------------------+
```

### Engineering Specifications (Updated — Parametric & Physical Fit):
1. **Bore & Silicone Lining Compensation:**
   - Standard Olympic sleeve OD is `50.0 mm`. With `2.0 mm` silicone tape on the inner jaw (`4.0 mm` diametral thickness), the **bare printed bore ID must be `54.4 mm`** so the **lined effective ID is `50.4 mm`** (previously `50.4 mm` was ambiguously listed without subtracting tape thickness).
   - A `50 mm` test ring coupon must be printed and test-fitted on the target barbell sleeve before committing final STLs.
2. **Material:** Printed in PETG (100% infill) or SLA Tough 2000 Resin for dynamic impact resistance without brittle shattering. **PLA is excluded** because it creeps under continuous clamping preload and cracks under barbell drop impacts.
3. **Inner Lining:** `2.0 mm` high-tack silicone rubber foam tape bonded inside the upper and lower clamping jaws.
4. **Magnetic Anchoring:** Four embedded N52 neodymium disc magnets (`10 mm diameter x 3 mm thickness`) press-fitted flush into the inner jaw to magnetically lock against steel barbell sleeves.
5. **Cam-Lever vs. Screw-Tight Collar (PDF Risk 08 Tradeoff):**
   - *Limitation:* Many Olympic barbells have **free-spinning sleeves** on bearings/bushings. Clamping onto a rotating sleeve allows the pod to roll if the bar rotates in the lifter's hands. Target bars should be checked; if sleeve rotation occurs, mount on the **non-rotating inner bar shaft** (with a `28–30 mm` adapter bushing) or use the sacral clip.
   - *Cam-Lever Justification:* PDF Risk 08 recommends screw-tight collars over pure friction mounts. This design uses an **over-center cam lever with an M4 stainless-steel tension screw and a brass heat-set insert / captive M4 nut** (never bare PETG threads, which creep) so it achieves screw-collar clamping force with 1-second quick-release between sets.

---

## 3. L5–S1 Sacral Belt Clip & Electronics Pod

For bodyweight push-ups and core kinematics:
- **Mounting Point:** The L5–S1 sacral junction (pelvic center of mass).
- **Design:** Low-profile ergonomic curved clip that slides firmly over a standard `40 mm` nylon training belt.
- **Orientation Keying:** Physical keyed slot ensuring the IMU cannot be mounted upside down or at an angle relative to the spine.
- **Pod Dimensions (Revised for Physical Stack-Up):**
  - Previously estimated `48 mm x 36 mm x 16 mm` (~38 g) is too small once `2.5 mm` walls/gasket, a `603450` 650 mAh LiPo (`~6 x 34 x 50 mm`), ESP32-S3 Mini, BMI270 breakout, TP4056 Type-C board, and 1027 coin motor are stacked.
  - Revised target external envelope: **`~58 mm x 42 mm x 22 mm`** (parametric in `hardware/cad/electronics_pod.scad`, to be finalized after measuring procured parts; target weight `~48–55 g`).
- **Ingress Protection (Goal, Not Certified Spec):** True IP54 with an open USB-C cutout and slide switch is not achievable without an external silicone port plug and sealed switch boot; treat water/sweat resistance as a design goal (internal conformal coating + lid perimeter groove).
