// MR-Fit 2.0 — Parametric 50mm Olympic Barbell Quick-Lock Clamp (PETG / SLA Tough)
// Note: Verify with a printed test ring coupon before final STL sign-off.
// OpenSCAD units: millimeters (mm)

$fn = 96;

// --- Parametric Dimensions ---
sleeve_od            = 50.0;   // Standard Olympic sleeve OD
lined_clearance      = 0.4;    // Target clearance after silicone compression
silicone_tape_thick  = 2.0;    // 2.0 mm inner jaw silicone foam tape
bare_bore_d          = sleeve_od + lined_clearance + (2 * silicone_tape_thick); // 54.4 mm

clamp_wall_thick     = 5.0;
clamp_width          = 28.0;
jaw_gap              = 4.0;    // Clamping travel gap
cam_ear_len          = 18.0;
m4_screw_d           = 4.3;    // M4 clearance hole
m4_nut_af            = 7.2;    // M4 captive nut across flats (prevents PETG thread creep)
m4_nut_h             = 3.4;

magnet_d             = 10.2;   // 10mm x 3mm N52 disc magnet pocket
magnet_depth         = 3.0;

pod_mount_w          = 36.0;
pod_mount_l          = 46.0;
pod_mount_h          = 4.0;

module barbell_clamp() {
    outer_r = (bare_bore_d / 2) + clamp_wall_thick;
    inner_r = bare_bore_d / 2;

    difference() {
        union() {
            // Main C-clamp ring
            cylinder(h = clamp_width, r = outer_r, center = true);

            // Cam-lever tension ears (+X side)
            translate([outer_r + (cam_ear_len / 2) - 2, 0, 0])
                cube([cam_ear_len, 16.0, clamp_width], center = true);

            // Flat pod mounting boss (-X side)
            translate([-(outer_r + pod_mount_h / 2 - 1), 0, 0])
                cube([pod_mount_h, pod_mount_w, pod_mount_l], center = true);
        }

        // Bare bore for 50.4mm lined ID (54.4mm printed)
        cylinder(h = clamp_width + 2, r = inner_r, center = true);

        // Jaw split gap for cam clamping travel
        translate([outer_r / 2 + cam_ear_len / 2, 0, 0])
            cube([outer_r + cam_ear_len + 4, jaw_gap, clamp_width + 2], center = true);

        // M4 cam-lever tension screw bore (Y-axis through ears)
        translate([outer_r + cam_ear_len - 7, 0, 0])
            rotate([90, 0, 0])
                cylinder(h = 24, d = m4_screw_d, center = true);

        // Captive M4 hex nut pocket on bottom ear (prevents PETG creep)
        translate([outer_r + cam_ear_len - 7, -8.0 + m4_nut_h / 2, 0])
            rotate([90, 0, 0])
                cylinder(h = m4_nut_h + 0.5, d = m4_nut_af / cos(30), $fn = 6, center = true);

        // 4x N52 magnet pockets on inner bore (upper & lower quadrants)
        for (ang = [135, 225]) {
            for (z_off = [-7.5, 7.5]) {
                rotate([0, 0, ang])
                    translate([inner_r + (magnet_depth / 2) - 0.5, 0, z_off])
                        rotate([0, 90, 0])
                            cylinder(h = magnet_depth + 1.0, d = magnet_d, center = true);
            }
        }
    }
}

barbell_clamp();
