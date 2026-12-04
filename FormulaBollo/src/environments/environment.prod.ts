import { Season } from "../shared/models/season";

export const environment = {
  production: true,
  // Insertar la clave PrimeUI Community; caduca cada 12 meses.
  primengLicense: '',
  apiUrl: "https://formulabollo.es:8443",
  wsUrl: "wss://formulabollo.es:8443/ws/cache-version",
  // Solo valor de reserva; el servidor es la fuente de verdad.
  seasonActual: new Season(3, "Temporada 3", 3)
};
