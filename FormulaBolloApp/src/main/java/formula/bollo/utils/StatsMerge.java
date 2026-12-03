package formula.bollo.utils;

/** Reglas comunes al fusionar las estadísticas de un mismo piloto o equipo repartidas en varias temporadas. */
public final class StatsMerge {
    private StatsMerge() {
    }

    /** Mejor posición: el mínimo de las positivas; null significa "sin resultados". */
    public static Integer bestPosition(Integer a, Integer b) {
        if (a == null || a <= 0)
            return b == null || b <= 0 ? null : b;
        if (b == null || b <= 0)
            return a;
        return Math.min(a, b);
    }

    /** Media de posiciones ponderada por las carreras terminadas de cada parte, con 4 decimales. */
    public static Double weightedAverage(Double averageA, int racesA, Double averageB, int racesB) {
        int total = racesA + racesB;
        if (total == 0)
            return null;
        // Las posiciones son enteras: recuperamos sus sumas antes de redondear la media conjunta.
        long positionsA = racesA == 0 ? 0 : Math.round(averageA * racesA);
        long positionsB = racesB == 0 ? 0 : Math.round(averageB * racesB);
        return Math.round((double) (positionsA + positionsB) / total * 10000d) / 10000d;
    }
}
