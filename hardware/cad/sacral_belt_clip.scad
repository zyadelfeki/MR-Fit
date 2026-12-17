// MR-Fit 2.0 — Parametric L5-S1 Sacral Belt Clip (Bodyweight Push-Up Kinematics)
// Slides onto a standard 40mm nylon training belt with keyed pod orientation.

$fn = 64;

belt_width     = 41.0;   // 40mm belt + 1mm clearance
belt_thick     = 4.5;
clip_wall      = 3.0;
clip_len       = 48.0;

module sacral_belt_clip() {
    difference() {
        // Outer clip body
        cube([clip_len, belt_width + 2 * clip_wall, belt_thick + 2 * clip_wall], center = true);

        // Belt pass-through slot
        cube([clip_len + 2, belt_width, belt_thick], center = true);

        // Orientation keyway on top face
        translate([0, 0, (belt_thick + 2 * clip_wall) / 2 - 0.8])
            cube([30.0, 12.0, 2.0], center = true);
    }
}

sacral_belt_clip();
