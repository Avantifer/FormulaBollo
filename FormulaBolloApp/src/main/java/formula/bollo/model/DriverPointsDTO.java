package formula.bollo.model;

import formula.bollo.enums.PositionChange;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

@Data
public class DriverPointsDTO {
    private DriverDTO driver;
    private int totalPoints;
    private PositionChange positionChange;
    private int positionChangeAmount;
    private int rank;
    @JsonIgnore private int wins;
    @JsonIgnore private int seconds;

    public DriverPointsDTO(DriverDTO driver, int totalPoints, PositionChange positionChange, int positionChangeAmount) {
        this(driver, totalPoints);
        this.positionChange = positionChange;
        this.positionChangeAmount = positionChangeAmount;
    }

    public DriverPointsDTO(DriverDTO driver, int totalPoints) {
        this.driver = driver;
        this.totalPoints = totalPoints;
    }
}