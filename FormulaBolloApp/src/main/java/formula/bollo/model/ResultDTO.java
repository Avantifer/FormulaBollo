package formula.bollo.model;

import com.fasterxml.jackson.annotation.JsonProperty;

import formula.bollo.utils.ResultPoints;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class ResultDTO {
    private Long id;
    private RaceDTO race;
    private DriverDTO driver;
    private PositionDTO position;
    private int fastlap;
    private int pole;

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    public int getPoints() {
        return ResultPoints.calculate(this);
    }
}
