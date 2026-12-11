package formula.bollo.utils;

import java.util.Comparator;

import formula.bollo.entity.Result;
import formula.bollo.entity.Sprint;
import formula.bollo.model.ResultDTO;

public final class ResultPoints {
    public static final Comparator<ResultDTO> BY_POINTS_DESC_THEN_DRIVER_ID = Comparator
            .comparingInt((ResultDTO result) -> calculate(result)).reversed()
            .thenComparing(result -> result.getDriver().getId());

    private ResultPoints() { }

    public static int calculate(Sprint sprint) {
        return sprint == null || sprint.getPosition() == null ? 0 : sprint.getPosition().getPoints();
    }

    public static int calculate(Result result) {
        return calculate(result.getPosition() == null ? null : result.getPosition().getPoints(), result.getFastlap());
    }

    public static int calculate(ResultDTO result) {
        return calculate(result.getPosition() == null ? null : result.getPosition().getPoints(), result.getFastlap());
    }

    /** La vuelta rápida puntúa también sin posición de llegada. */
    private static int calculate(Integer positionPoints, int fastlap) {
        return (positionPoints == null ? 0 : positionPoints) + fastlap;
    }
}
