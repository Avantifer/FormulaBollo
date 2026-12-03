package formula.bollo.utils;

import java.util.Comparator;
import java.util.function.Function;
import java.util.function.ToIntFunction;

/** El primer registro de la última temporada es el principal del piloto. */
public final class PrincipalDriver {
    private PrincipalDriver() {
    }

    public static <T> Comparator<T> order(ToIntFunction<T> season, Function<T, Long> id) {
        return Comparator.comparingInt(season).reversed().thenComparing(id);
    }
}
