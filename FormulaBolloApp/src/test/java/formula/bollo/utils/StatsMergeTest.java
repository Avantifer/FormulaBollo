package formula.bollo.utils;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class StatsMergeTest {
    @Test
    void noFinishesHaveNoBestOrAveragePosition() {
        Integer absentPosition = null;
        Double absentAverage = null;
        assertThat(StatsMerge.bestPosition(absentPosition, absentPosition)).isNull();
        assertThat(StatsMerge.weightedAverage(absentAverage, 0, absentAverage, 0)).isNull();
    }

    @Test
    void absentPositionsDoNotHideFinishedResultsInEitherOrder() {
        Integer absentPosition = null;
        Double absentAverage = null;
        assertThat(StatsMerge.bestPosition(absentPosition, 3)).isEqualTo(3);
        assertThat(StatsMerge.bestPosition(3, absentPosition)).isEqualTo(3);
        assertThat(StatsMerge.weightedAverage(absentAverage, 0, 2.5, 2)).isEqualTo(2.5);
        assertThat(StatsMerge.weightedAverage(2.5, 2, absentAverage, 0)).isEqualTo(2.5);
    }
}
