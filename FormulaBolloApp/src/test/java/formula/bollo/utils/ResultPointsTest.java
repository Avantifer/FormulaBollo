package formula.bollo.utils;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import formula.bollo.entity.Sprint;
import formula.bollo.entity.SprintPosition;

class ResultPointsTest {
    @Test
    void sprintPointsComeFromItsPositionAndMissingSprintOrPositionScoresZero() {
        assertThat(ResultPoints.calculate(new Sprint(null, null, null, new SprintPosition(null, 1, 8))))
                .isEqualTo(8);
        assertThat(ResultPoints.calculate(new Sprint(null, null, null, new SprintPosition(null, 10, 0))))
                .isZero();
        assertThat(ResultPoints.calculate(new Sprint(null, null, null, null))).isZero();
        assertThat(ResultPoints.calculate((Sprint) null)).isZero();
    }
}
