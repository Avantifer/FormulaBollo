package formula.bollo.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import formula.bollo.utils.ResultPoints;
import tools.jackson.databind.json.JsonMapper;

class ResultDTOJsonTest {
    private final JsonMapper json = JsonMapper.builder()
            .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

    @ParameterizedTest
    @CsvSource({"25,1,26", "25,0,25", "0,0,0", ",1,1", ",0,0"})
    void serializedPointsAreComputedIncludingFastlapWithoutPosition(Integer positionPoints, int fastlap, int expected) {
        ResultDTO result = new ResultDTO(null, null, null,
                positionPoints == null ? null : new PositionDTO(1L, 1, positionPoints), fastlap, 0);
        var wire = json.readTree(json.writeValueAsString(result));
        assertThat(wire.has("points")).isTrue();
        assertThat(wire.get("points").asInt()).isEqualTo(expected).isEqualTo(ResultPoints.calculate(result));
        // A computed getter must follow edits rather than retain a previously mapped total.
        result.setPosition(new PositionDTO(2L, 2, 18));
        result.setFastlap(0);
        assertThat(json.readTree(json.writeValueAsString(result)).get("points").asInt()).isEqualTo(18);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ",\"points\":999999", ",\"points\":null", ",\"points\":{\"forged\":true}"})
    void pointsAreIgnoredOnAdminInput(String points) {
        ResultDTO result = json.readValue("{\"position\":{\"id\":1,\"positionNumber\":1,\"points\":25},"
                + "\"fastlap\":1,\"pole\":0" + points + "}", ResultDTO.class);
        assertThat(ResultPoints.calculate(result)).isEqualTo(26);
        assertThat(json.readTree(json.writeValueAsString(result)).get("points").asInt()).isEqualTo(26);
    }
}
