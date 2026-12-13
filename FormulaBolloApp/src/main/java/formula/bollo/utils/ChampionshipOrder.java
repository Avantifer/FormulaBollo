package formula.bollo.utils;

import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;
import java.util.function.Function;
import java.util.function.ObjIntConsumer;
import java.util.function.Predicate;

import formula.bollo.entity.Result;

/** Championship countback is based only on race results. Names break display ties, not ranks. */
public final class ChampionshipOrder {
    private static final Pattern VACANT = Pattern.compile("(?i)^vacante[0-9]*$");

    private ChampionshipOrder() {}

    public record Score(int points, int wins, int seconds, String name, Long id) {}

    private static final Comparator<Score> COUNTBACK = Comparator.comparingInt(Score::points).reversed()
            .thenComparing(Comparator.comparingInt(Score::wins).reversed())
            .thenComparing(Comparator.comparingInt(Score::seconds).reversed());
    private static final Comparator<Score> ORDER = COUNTBACK
            .thenComparing(Score::name, String.CASE_INSENSITIVE_ORDER).thenComparing(Score::id);

    public static <T> Comparator<T> comparator(Function<T, Score> score) {
        return Comparator.comparing(score, ORDER);
    }

    public static int finishes(List<Result> results, int position) {
        return (int) results.stream().filter(result -> result.getPosition() != null
                && result.getPosition().getPositionNumber() == position).count();
    }

    public static boolean vacant(String name) {
        return name != null && VACANT.matcher(name).matches();
    }

    public static <T> void rank(List<T> ordered, Function<T, Score> score, ObjIntConsumer<T> setRank,
            Predicate<T> eligible) {
        Score previous = null;
        int index = 0;
        int rank = 0;
        for (T entry : ordered) {
            if (!eligible.test(entry)) continue;
            Score current = score.apply(entry);
            index++;
            if (previous == null || COUNTBACK.compare(previous, current) != 0) rank = index;
            setRank.accept(entry, rank);
            previous = current;
        }
    }
}
