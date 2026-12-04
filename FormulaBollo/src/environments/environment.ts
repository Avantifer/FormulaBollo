import { Season } from "../shared/models/season";

export const environment = {
  production: false,
  // Insertar la clave PrimeUI Community; caduca cada 12 meses.
  primengLicense: '',
  apiUrl: "http://localhost:8080",
  wsUrl: "ws://localhost:8080/ws/cache-version",
  // Solo valor de reserva; el servidor es la fuente de verdad.
  seasonActual: new Season(3, "Temporada 3", 3)
};
