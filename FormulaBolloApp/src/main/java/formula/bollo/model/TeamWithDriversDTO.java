package formula.bollo.model;

import formula.bollo.enums.PositionChange;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class TeamWithDriversDTO {
    private TeamDTO team;
    private DriverPointsDTO driver1;
    private DriverPointsDTO driver2;
    private Integer totalPoints;
    private PositionChange positionChange;
    private int positionChangeAmount;
    private int rank;
    @JsonIgnore private int wins;
    @JsonIgnore private int seconds;
    public TeamWithDriversDTO(TeamDTO team, DriverPointsDTO driver1, DriverPointsDTO driver2,
            Integer totalPoints, PositionChange positionChange, int positionChangeAmount) {
        this.team = team;
        this.driver1 = driver1;
        this.driver2 = driver2;
        this.totalPoints = totalPoints;
        this.positionChange = positionChange;
        this.positionChangeAmount = positionChangeAmount;
    }
}
