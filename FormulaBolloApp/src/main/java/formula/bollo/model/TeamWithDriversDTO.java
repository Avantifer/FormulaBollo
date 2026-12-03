package formula.bollo.model;

import java.util.List;

import formula.bollo.enums.PositionChange;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class TeamWithDriversDTO {
    private TeamDTO team;
    private List<DriverPointsDTO> drivers = List.of();
    private Integer totalPoints;
    private PositionChange positionChange;
    private int positionChangeAmount;
    private int rank;
    @JsonIgnore private int wins;
    @JsonIgnore private int seconds;
    public TeamWithDriversDTO(TeamDTO team, List<DriverPointsDTO> drivers,
            Integer totalPoints, PositionChange positionChange, int positionChangeAmount) {
        this.team = team;
        this.drivers = drivers;
        this.totalPoints = totalPoints;
        this.positionChange = positionChange;
        this.positionChangeAmount = positionChangeAmount;
    }
}
