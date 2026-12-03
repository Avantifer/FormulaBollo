import { DriverPoints } from "./driverPoints";
import { Team } from "./team";

export interface TeamWithDrivers {
  team: Team;
  drivers: DriverPoints[];
  totalPoints: number;
  rank?: number;
  positionChange: string;
  positionChangeAmount: number;
}
