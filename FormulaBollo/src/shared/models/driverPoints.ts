import { Driver } from "./driver";

export interface DriverPoints {
  driver: Driver;
  totalPoints: number;
  rank?: number;
  positionChange: string;
  positionChangeAmount: number;
}
