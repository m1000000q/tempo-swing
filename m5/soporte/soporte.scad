// Soporte del M5StickC PLUS2 para la punta del grip del putter, estilo Garmin CT10.
//  - Abajo: un tornillo que se enrosca en el agujerito de la tapa de la punta del grip (~2 mm) y
//    entra en la varilla hueca. Dos opciones (metal = true/false):
//      metal: un tornillo hexagonal M4 x 20 de ferretería, trabado en un hueco hexagonal de la placa
//             (queda debajo del M5). Recomendado: firme y no se rompe.
//      impreso: rosca gruesa impresa (frágil con un agujero tan chico; sirve para probar).
//  - Arriba: una placa donde el M5 se atornilla acostado (horizontal) con sus dos agujeros M2 de
//    atrás (los dos sin tornillo, arriba del conector; medidos en foto: ~16 mm entre sí, a ~8,5 mm
//    del borde de abajo). Los agujeros de la placa son ranuras: sirven de 14 a 18 mm. Tornillos M2 x 6 mm.
// Medidas en mm. Las de "Grip" son las que hay que medir; el resto sale del plano oficial del M5.
// Para cambiar una medida: abrir este archivo en OpenSCAD (gratis), cambiar el número, F6, Exportar STL.

/* [Grip: MEDIR] */
grip_end_d   = 28;   // diámetro de la punta del grip (si es ovalada, el más chico)
hole_d       = 2;    // diámetro del agujerito de la tapa de la punta (medido: 1,5–2 mm)
metal        = true; // true: tornillo hexagonal M4 de metal; false: tornillo impreso
hole_depth   = 15;   // abajo de la tapa la varilla es hueca: 12 mm de tornillo entran siempre

/* [M5StickC PLUS2, del plano oficial] */
m5_l = 48;           // largo
m5_w = 24;           // ancho
m5_r = 3;            // radio de las esquinas
screw_gap = 16;      // distancia entre los dos agujeros M2 (medida en foto)
slot_play = 1.0;     // juego de las ranuras hacia cada lado (16 ± 2 mm entre agujeros)
screw_from_end = 8.5;// de los agujeros al borde de abajo del M5

/* [Pieza] */
plate_t   = 3.0;     // espesor de la placa
boss_h    = 1.5;     // separadores bajo el M5 (el dorso tiene relieves de ~1 mm)
boss_d    = 5.0;
m2_clear  = 2.4;     // agujero de paso para M2
disc_h    = 2.5;     // disco que apoya en la punta del grip (deja lugar a las cabezas de los M2)
screw_len = min(12, hole_depth - 1);
screw_core = hole_d + 0.4;      // núcleo apenas más grueso que el agujero: el filete corta la goma de la tapa
screw_thread = 1.6;             // alto del filete
screw_pitch = 2.5;

/* [Tornillo de metal] */
hex_flats = 7.0;      // cabeza hexagonal M4: 7 mm entre caras
hex_h     = 3.0;      // alto de la cabeza (M4: 2,8)
m4_clear  = 4.3;

$fn = 64;

hole_y = -m5_l / 2 + screw_from_end;   // agujeros M2, sobre el eje largo (y); el centro del M5 sobre el tornillo

module rounded_rect(l, w, r, h) {
    linear_extrude(h) offset(r) square([w - 2 * r, l - 2 * r], center = true);
}

module grip_screw() {
    translate([0, 0, -screw_len]) {
        cylinder(d = screw_core, h = screw_len);
        linear_extrude(height = screw_len - 1.5, twist = -360 * (screw_len - 1.5) / screw_pitch, slices = 120)
            translate([screw_thread / 2, 0]) circle(d = screw_core + screw_thread / 2);
        translate([0, 0, -2]) cylinder(d1 = 1.5, d2 = screw_core, h = 2);   // punta para empezar a roscar
    }
}

module plate() {
    difference() {
        union() {
            translate([0, 0, disc_h]) rounded_rect(m5_l, m5_w, m5_r, plate_t);   // placa del tamaño del M5
            cylinder(d = min(grip_end_d, m5_w), h = disc_h + 0.01);              // apoya en la punta del grip
            // separadores bajo los agujeros M2, y dos apoyos en la otra punta para que no se balancee
            for (x = [-screw_gap / 2, screw_gap / 2]) {
                hull() for (dx = [-slot_play, slot_play])
                    translate([x + dx, hole_y, disc_h + plate_t]) cylinder(d = boss_d, h = boss_h);
                translate([x, m5_l / 2 - 5, disc_h + plate_t]) cylinder(d = boss_d, h = boss_h);
            }
        }
        // agujeros de paso M2 (los tornillos entran desde abajo de la placa)
        for (x = [-screw_gap / 2, screw_gap / 2]) hull() for (dx = [-slot_play, slot_play])
            translate([x + dx, hole_y, -1]) cylinder(d = m2_clear, h = 20);
        // tornillo de metal: paso M4 y la cabeza hexagonal embutida desde arriba (no gira)
        if (metal) {
            translate([0, 0, -1]) cylinder(d = m4_clear, h = 20);
            translate([0, 0, disc_h + plate_t - hex_h]) cylinder(d = hex_flats / cos(30) + 0.3, h = hex_h + 1, $fn = 6);
        }
    }
}

union() {
    plate();
    if (!metal) grip_screw();
}

// para ver cómo queda: el M5 encima (no se imprime; descomentar)
// %translate([0, 0, disc_h + plate_t + boss_h]) rounded_rect(m5_l, m5_w, m5_r, 14);
