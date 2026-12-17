// MR-Fit 2.0 — Parametric Electronics Pod Enclosure (PETG / SLA Tough)
// Sized for 603450 650mAh LiPo + ESP32-S3 Mini + BMI270 + TP4056 Type-C + 1027 Coin Motor
// Note: Finalize internal standoffs after measuring procured components.

$fn = 64;

// --- Parametric Dimensions (mm) ---
inner_l      = 53.0;   // Fits 50mm LiPo + clearance
inner_w      = 37.0;   // Fits 34mm LiPo + clearance
inner_h      = 17.0;   // Stack-up height for LiPo + PCB + ESP32-S3
wall         = 2.5;
gasket_groov = 1.2;

usbc_w       = 10.0;
usbc_h       = 4.5;
switch_w     = 9.0;
switch_h     = 4.0;

module pod_base() {
    ext_l = inner_l + 2 * wall;
    ext_w = inner_w + 2 * wall;
    ext_h = inner_h + wall;

    difference() {
        // Outer shell
        cube([ext_l, ext_w, ext_h], center = true);

        // Inner cavity
        translate([0, 0, wall / 2])
            cube([inner_l, inner_w, inner_h + 0.5], center = true);

        // USB-C charging port cutout (+X end)
        translate([ext_l / 2, 0, -ext_h / 2 + wall + 3.5])
            cube([wall + 2, usbc_w, usbc_h], center = true);

        // Physical slide power switch cutout (+Y side)
        translate([10, ext_w / 2, -ext_h / 2 + wall + 4.0])
            cube([switch_w, wall + 2, switch_h], center = true);
    }
}

pod_base();
