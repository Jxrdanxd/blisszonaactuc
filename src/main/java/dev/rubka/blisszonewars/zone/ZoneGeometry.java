package dev.rubka.blisszonewars.zone;

/**
 * Geometría de la zona, sin dependencias de Minecraft.
 * El "diámetro" es el diámetro del círculo o el lado del cuadrado.
 */
public final class ZoneGeometry {
    /** Paneles por anillo. 64: divisible entre 4 (cuadrado) y todos los yaw son exactos en la red. */
    public static final int SEGMENTS = 64;

    /** Tramo de pared: centro, ancho y yaw (Minecraft) de su cara exterior. */
    public record Segment(double x, double z, double width, float outwardYaw) {
    }

    private ZoneGeometry() {
    }

    public static boolean isCircle(String shape) {
        return !"square".equalsIgnoreCase(shape);
    }

    /** Bloques que (x, z) queda fuera de la zona. Cero o negativo = dentro. */
    public static double distanceOutside(boolean circle, double centerX, double centerZ, double diameter,
                                         double x, double z) {
        double dx = x - centerX;
        double dz = z - centerZ;
        double distance = circle ? Math.hypot(dx, dz) : Math.max(Math.abs(dx), Math.abs(dz));
        return distance - diameter / 2.0;
    }

    public static Segment segment(boolean circle, double centerX, double centerZ, double diameter, int index) {
        double[] from = corner(circle, centerX, centerZ, diameter, index);
        double[] to = corner(circle, centerX, centerZ, diameter, index + 1);
        float yaw;
        if (circle) {
            double middle = 2.0 * Math.PI * (index + 0.5) / SEGMENTS;
            yaw = yawTowards(Math.cos(middle), Math.sin(middle));
        } else {
            yaw = switch (index / (SEGMENTS / 4)) {
                case 0 -> 180.0f;   // lado norte mira al norte
                case 1 -> -90.0f;   // este
                case 2 -> 0.0f;     // sur
                default -> 90.0f;   // oeste
            };
        }
        return new Segment((from[0] + to[0]) / 2.0, (from[1] + to[1]) / 2.0,
                Math.hypot(to[0] - from[0], to[1] - from[1]), yaw);
    }

    /** Vértice {x, z} número {@code index} del perímetro (index = SEGMENTS cierra el anillo). */
    public static double[] corner(boolean circle, double centerX, double centerZ, double diameter, int index) {
        double r = diameter / 2.0;
        if (circle) {
            double angle = 2.0 * Math.PI * index / SEGMENTS;
            return new double[] {centerX + r * Math.cos(angle), centerZ + r * Math.sin(angle)};
        }
        int perSide = SEGMENTS / 4;
        int side = (index % SEGMENTS) / perSide;
        double t = -r + diameter * (index % perSide) / perSide;
        return switch (side) {
            case 0 -> new double[] {centerX + t, centerZ - r};
            case 1 -> new double[] {centerX + r, centerZ + t};
            case 2 -> new double[] {centerX - t, centerZ + r};
            default -> new double[] {centerX - r, centerZ - t};
        };
    }

    /** Yaw de Minecraft que mira hacia (x, z): la dirección de un yaw es (-sin, cos). */
    static float yawTowards(double x, double z) {
        return (float) Math.toDegrees(Math.atan2(-x, z));
    }

    /** "#RRGGBB" + opacidad 0..1 a ARGB. Si el texto no es válido usa {@code fallbackRgb}. */
    public static int argb(String hex, double opacity, int fallbackRgb) {
        int alpha = (int) Math.round(Math.max(0.0, Math.min(1.0, opacity)) * 255.0);
        return alpha << 24 | rgb(hex, fallbackRgb);
    }

    public static int rgb(String hex, int fallback) {
        if (hex == null) {
            return fallback;
        }
        String digits = hex.trim();
        if (digits.startsWith("#")) {
            digits = digits.substring(1);
        }
        return digits.matches("[0-9a-fA-F]{6}") ? Integer.parseInt(digits, 16) : fallback;
    }
}
