# Migración de esquema V001

> **V001 está archivada** en `db/migration/archive/` (decisión D9) y **no se ejecuta en producción**: solo sirve para
> reconstruir una base con el esquema anterior. Las rutas de abajo ya apuntan a esa carpeta.
>
> **No la ejecutes en producción.** El volcado del 18/11/2026 muestra que producción ya tiene el esquema nuevo
> (lo generó Hibernate): V001 falla con `ERROR 1060 Duplicate column name 'year'`. Solo sirve para una base que
> siga con el esquema anterior. Antes de lanzarla, comprueba que `SHOW COLUMNS FROM season LIKE 'year'` no
> devuelve nada.
>
> Si en un intento anterior quedó la fila `V001` en `schema_migration` sin que la migración terminara, es una
> marca falsa de la versión antigua del script. Anótalo antes de borrarla.

Alinea una base MariaDB con el **esquema anterior** (la de la copia `backup_20261102050001.sql`)
con el que esperan las entidades JPA del código actual.

| Fichero | Qué hace |
|---|---|
| `archive/V001__align_schema_with_code.sql` | Migración. No destructiva. |
| `archive/V001__rollback.sql` | Vuelta atrás al esquema original. |

## Qué cambia

| Cambio | Detalle |
|---|---|
| `season.year` | Columna nueva, obligatoria y única. Se rellena con el año de la primera carrera de la temporada (2023 y 2024 en la copia). |
| `race.name`, `flag_image`, `circuit_image` | Columnas nuevas. Antes estaban en `circuit` (con las imágenes como BLOB). `race.circuit_id` pasa a ser opcional. |
| `penalty.severity_id` → `penalty_severity_id` | Renombrada. |
| `fantasy_election.user_id` → `account_id` | Renombrada. Sigue como `TINYINT(4)`: con V001 solo admite cuentas hasta la 127. Producción ya es `BIGINT`. |
| `season_id` opcional | En 9 tablas que el código ya no usa (`result`, `sprint`, `fantasy_*`, `championship`, `constructor`, `configuration`): la temporada se deduce de la carrera. |
| Imágenes | `driver.driver_image`, `team.logo_image` y `team.car_image` pasan de BLOB/URL a **rutas relativas** a la carpeta `images/` (`drivers/season2/Avantifer/driver.webp`, ...). Lo anterior se conserva en `*_legacy`. |
| `cache` | Se inserta la fila `general_cache` (versión 0). |
| `schema_migration` | Tabla de control: `V001` se anota al final, solo si todo ha ido bien. |

No se borra nada: `circuit`, las columnas `*_legacy` y los `season_id` siguen en la base.
Cuando todo esté validado en producción se pueden eliminar a mano.

## Cómo aplicarla

1. **Para la aplicación** y haz copia de seguridad:
   ```bash
   mariadb-dump --single-transaction <base> > antes_V001.sql
   ```
2. Aplica la migración:
   ```bash
   mariadb <base> < FormulaBolloApp/db/migration/archive/V001__align_schema_with_code.sql
   ```
3. Comprueba:
   ```sql
   SELECT COUNT(*) FROM driver WHERE driver_image LIKE '%default%';   -- pilotos sin foto propia (4 en la copia: Mante, Alberto430 x2, Jolomo92)
   SELECT COUNT(*) FROM team   WHERE logo_image IS NULL OR car_image IS NULL;   -- debe dar 0
   SELECT COUNT(*) FROM race   WHERE name IS NULL;                              -- debe dar 0
   ```
4. Arranca la aplicación nueva. La carpeta `images/` debe estar donde apunta
   `spring.web.resources.static-locations` (`file:../images/` en desarrollo), porque ahora la
   base guarda rutas y no los bytes.

## Si falla a medias

Cada `ALTER` queda confirmado por separado y `V001` no se anota. No la repitas sobre esa base (se detiene en la
primera columna ya creada) ni lances el rollback, que presupone la migración completa: **restaura la copia**
`antes_V001.sql`, corrige la causa y vuelve a empezar. Nunca uses `--force`.

## Qué NO hace

- **No crea la temporada 3.** El frontend usa la 3 como actual (`environment.seasonActual`); la
  base solo tiene la 1 y la 2. Con la temporada actual sin datos, la portada sale vacía. Hay un
  `INSERT` comentado al final de la migración.
- **No copia imágenes.** Solo mapea por nombre a los ficheros que ya hay en `images/`. Un piloto o
  equipo nuevo necesita su carpeta (`drivers/season<N>/<Nombre_con_guiones_bajos>/driver.webp`,
  `teams/season<N>/<Equipo>/{car/car.avif,logo/logo.webp}`).
- El mapeo de imágenes está **fijado a las carpetas existentes** al generar el script. Si añades
  carpetas antes de migrar, hay que añadir sus filas en las tablas `tmp_*`.

## Cómo se probó (sobre una copia, nunca sobre producción)

- Migración sobre una copia limpia del volcado: sin errores; recuentos idénticos (41 pilotos,
  20 equipos, 50 carreras, 1.019 resultados, 31 cuentas, 205 elecciones) y las 181 rutas de
  imagen existen como fichero.
- Backend contra la base migrada: 44 de 44 endpoints GET responden 200; guardado de resultados,
  puntos de fantasy, elección de fantasy y alta de carrera funcionan.
- Rollback: el esquema queda idéntico al original (salvo la tabla vacía `schema_migration`) y los
  datos de imágenes coinciden byte a byte.

## Vuelta atrás

```bash
mariadb <base> < FormulaBolloApp/db/migration/archive/V001__rollback.sql
```
Válida justo tras migrar. Con datos nuevos escritos por la aplicación, las columnas `season_id`
de esas filas están a NULL; el script las rellena desde la carrera donde puede (`result`,
`sprint`, `fantasy_*`) y fallará en `championship`/`constructor`/`configuration` si hay filas
nuevas sin temporada. Los equipos creados después de migrar conservan en `car_image` la ruta, no los bytes.

# Migración V002: claves únicas

Sin clave única, un doble envío de resultados duplicaba filas y los puntos se contaban dos veces
(en la copia local hay 11 pares: 10 en Las Vegas, temporada 2, y 1 en Red Bull Ring, temporada 1).
Se aplica sobre el esquema actual de producción sin necesidad de V001 (sobre el esquema anterior, V001 va antes).
No es destructiva salvo la limpieza opcional.

| Fichero | Qué hace |
|---|---|
| `V002__find_duplicates.sql` | Solo lectura. Lista los duplicados de `result`, `sprint`, `fantasy_election` y `account.email`. |
| `V002__dedupe_results.sql` | **Destructiva, opcional.** Borra de `result` la fila de mayor id de cada par idéntico en `position_id`, `fastlap` y `pole`. Los pares que difieren (Escapa, carrera 11: 1º y 4º) no se tocan y se muestran: decide una persona qué fila es la buena. |
| `V002__unique_keys.sql` | Crea `result_race_driver_un`, `sprint_race_driver_un`, `fantasy_election_account_race_un` y `account_email_un`. Falla si queda algún duplicado. |
| `V002__rollback.sql` | Elimina las cuatro claves. No recupera las filas que borró la limpieza. |

Orden: parar la aplicación, copia (`mariadb-dump --single-transaction <base> > antes_V002.sql`),
`find_duplicates`, `dedupe_results` si procede, resolver a mano lo que quede, `unique_keys`.
El DDL de MariaDB confirma cada `ALTER` por separado: si uno falla, pueden haberse creado ya las
anteriores. Corrige los datos, elimina esas claves, borra la fila V002 de `schema_migration` y repite.

Con la clave aplicada, el backend responde 409 («Otro guardado simultáneo…») en lugar de duplicar
cuando dos guardados de la misma carrera coinciden.

En el volcado del 18/11/2026 no hay duplicados en `result`, `sprint` ni `fantasy_election`. En el servidor,
`account` ya tiene una clave única sobre `email` (`UKq0uja26qgu1atulenwup9rxyr`, `SHOW CREATE TABLE` del
2026-12-03): `account_email_un` queda como segundo índice sobre la misma columna, redundante pero inofensivo.

## Pruebas

- `test/run_v002.sh`: V002 y su vuelta atrás sobre el esquema anterior con duplicados.
- `test/run_production.sh`: sobre `test/production_schema.sql` (estructura de producción sin datos; `account`
  copiada del servidor el 2026-12-03), comprueba que V001 no deja marca y que V002, V003, V005 y V006 se aplican y se revierten,
  incluidos los índices de las claves foráneas.
- `ProductionSchemaTest`: lee y escribe las entidades contra esa estructura con V002, V003, V005 y V006. Se ejecuta en la CI; en local
  necesita `PRODUCTION_SCHEMA_JDBC_URL`. Diferencias conocidas con las entidades: `cache.version` es `smallint` y
  `season.year` es texto.

# Migración V003: puntos, precios fantasy y nombres de carrera

Crea las cuatro claves únicas fantasy por `(race_id, driver_id)` o `(race_id, team_id)` y
`race_season_name_un (season_id, name)`. El informe `V003__find_duplicates.sql` es de solo lectura;
los pares con NULL no colisionan, igual que en los índices UNIQUE de MariaDB.

Orden: parar todas las instancias que escriben, hacer copia (`antes_V003.sql`), completar V002,
ejecutar el informe V003, resolver a mano los duplicados y aplicar `V003__unique_keys.sql` sin `--force`.
La comprobación previa requiere `CREATE TEMPORARY TABLES`: rechaza duplicados con 1062 antes de cambiar
el esquema o registrar V003. Una repetición también falla antes de añadir claves. Otros fallos DDL pueden
dejar claves parciales porque MariaDB confirma cada ALTER: seguir la recuperación indicada en la cabecera.

Instalar este backend antes de reabrir escrituras: la versión anterior inserta puntos/precios antes de
ejecutar los borrados y falla con las nuevas claves. Si se usa generación automática de esquema, evitar
que el arranque cree las claves antes de revisar los duplicados y aplicar la migración manual.
V001 no se ejecuta sobre el esquema actual de producción.

## Datos heredados anotados, sin cambio

- Elecciones Fantasy 68 (carrera 26, `driver_three_id=19`) y 217 (carrera 44, `team_one_id=9`):
  la carrera es de la temporada 2 y la referencia es de la temporada 1. Esa referencia no
  puntúa. La temporada está cerrada: no se corrigen.
- Carreras 62 (Silverstone, 2025-07-29 18:00) y 63 (Spa, 2025-07-27 09:00): la fecha va en
  orden contrario al id. La fecha real de Silverstone está sin confirmar y no se cambia.
  `GET /races/all` no ordena, así que sus desplegables siguen el orden que devuelve la base.
  Cambiar la fecha altera el orden del calendario y de los precios Fantasy.

## V004: filas de no participantes de la temporada 3

`V004__remove_non_participants.sql` recibe los dos ids en `@driver_a` y `@driver_b`.
Antes de crear respaldos exige que existan, sean distintos, pertenezcan a la temporada
**número** 3 y tengan exactamente el mismo nombre. Para cada carrera consulta todo el
fin de semana: solo borra las filas sin posición/pole/vuelta rápida de un id si el otro
tiene evidencia en `result` o `sprint`. Si ninguno tiene evidencia, conserva ambos.
No modifica sanciones, puntos ni precios; sprint solo aporta posición como evidencia.

Parar todas las escrituras, hacer copia (`mariadb-dump --single-transaction <base> > antes_V004.sql`),
revisar los ids y ejecutar con `mariadb <base> < V004__remove_non_participants.sql`, sin `--force`.
Copia primero las filas completas a `v004_result_backup` y `v004_sprint_backup` y las muestra
con SELECT antes del DELETE; respaldo y borrado se confirman juntos. El SELECT es informativo:
el mismo script continúa con el borrado. Las tablas de respaldo se crean fuera de la transacción
por el commit implícito del DDL. Repetir conserva el primer respaldo y no vuelve a borrar filas.

`V004__rollback.sql` restaura las filas completas con sus ids, sin duplicarlas ni eliminar el
respaldo; aborta ante conflictos con datos nuevos. Ejecutarlo con la app parada y sin cambios
de esquema desde la limpieza. No registra ninguna versión en `schema_migration`.

Prueba aislada: `bash db/migration/test/run_v004.sh`. Requiere Docker y la imagen `mariadb:10.6.22`;
crea un contenedor desechable sin puertos publicados y sin conectarse a servidores existentes.
Usa nombres inventados y comprueba ambas direcciones, evidencia solo sprint, flags sin posición,
ausencia de evidencia, guardias, datos ajenos intactos, repetición y rollback repetido.

`V003__rollback.sql` conserva los datos y V002. Repone o conserva los índices originales de las FK
en el mismo ALTER que elimina cada clave única. Presupone una V003 completa y los nombres de índices
de `test/production_schema.sql`; revisar `SHOW CREATE TABLE` si el servidor difiere.

## V005: confirmación de correo y eliminación de cuentas

Con todas las escrituras paradas, hacer copia (`mariadb-dump --single-transaction <base> > antes_V005.sql`)
y aplicar a mano `V005__email_confirmation_and_account_deletion.sql`, sin `--force`.
Añade `email_confirmed TINYINT(1) NOT NULL DEFAULT 0` y `deleted_at DATETIME NULL`.
Confirma todas las cuentas existentes solo la primera vez, con marca V005 en `schema_migration`;
las nuevas quedan pendientes incluso si se repite el script. Si falla un ALTER, corregir la causa
y repetir con la aplicación parada: el relleno y la marca se confirman juntos tras el DDL.
Instalar el backend nuevo antes de reabrir las escrituras. No requiere Flyway ni V001 en producción.

`V005__rollback.sql` elimina ambas columnas y la marca, conservando las cuentas y elecciones.
Se puede repetir; pierde los estados de confirmación y fechas de eliminación, y no revierte la anonimización.

Prueba aislada: `bash db/migration/test/run_v005.sh`, con Docker y `mariadb:10.6.22` desechable,
sin puertos publicados. Comprueba cuentas previas confirmadas, nuevas pendientes, repetición y rollback limpio.
`run_production.sh` también comprueba V005 sobre el esquema de producción y `run_v004.sh` la aplica
antes de comprobar la limpieza de resultados. Preparar con V005 y V006 la base desechable que use `ProductionSchemaTest`.

## V009: precios de escuderías de la carrera equivocada

Mueve de la carrera 3 (temporada 1) a la 51 (primera de la temporada 3) los precios de `fantasy_price_team` de
escuderías de la temporada 3. Con la aplicación parada y copia previa
(`mariadb-dump --single-transaction <base> > antes_V009.sql`), aplicar a mano
`V009__move_misplaced_team_prices.sql`, sin `--force`. Guarda las filas originales en
`v009_fantasy_price_team_backup`, aborta sin cambios si los ids no cuadran o si la 51 ya tiene precio de alguna de
esas escuderías, y se puede repetir. `V009__rollback.sql` devuelve las filas a la carrera 3.
Prueba aislada: `bash FormulaBolloApp/db/migration/test/run_v009.sh` (Docker); la ejecuta la CI.

## V008: precios Fantasy manuales

Con todas las escrituras paradas y copia previa (`mariadb-dump --single-transaction <base> > antes_V008.sql`),
aplicar a mano `V008__manual_fantasy_prices.sql` con un usuario administrador, sin `--force`. Añade
`manual BOOLEAN NOT NULL DEFAULT FALSE` a `fantasy_price_driver` y `fantasy_price_team`; las filas previas quedan
como automáticas. Aplicarla antes de arrancar el backend nuevo. Repetirla conserva las marcas.
`V008__rollback.sql` quita columnas y marca y conserva los precios. La prueban `run_production.sh` y la CI antes de
`ProductionSchemaTest`.

## V007: reenvíos de confirmación

Con todas las escrituras paradas y copia previa (`mariadb-dump --single-transaction <base> > antes_V007.sql`),
aplicar a mano `V007__confirmation_resends.sql` con un usuario administrador, sin `--force`. Añade
`account.confirmation_resends INT NOT NULL DEFAULT 0` (máximo 5 reenvíos por cuenta). Aplicarla antes de arrancar el
backend nuevo. Repetirla conserva los contadores. `V007__rollback.sql` quita columna y marca. La prueban
`run_production.sh` y la CI antes de `ProductionSchemaTest`.

## V006: versión de token por cuenta

Con todas las escrituras paradas y copia previa (`mariadb-dump --single-transaction <base> > antes_V006.sql`),
aplicar a mano `V006__account_token_version.sql` con un usuario administrador, sin `--force`. Añade
`account.token_version INT NOT NULL DEFAULT 0`; cerrar sesión la incrementa y anula las sesiones anteriores.
Aplicarla antes de arrancar el backend nuevo. Repetirla conserva las versiones.

`V006__rollback.sql` quita columna y marca; los tokens revocados sin caducar vuelven a valer.

Pruebas: `bash FormulaBolloApp/db/migration/test/run_v006.sh` (Docker). `run_production.sh` también aplica y
revierte V006, y la CI la carga antes de `ProductionSchemaTest`.

## V010: índices de nombres

`test/production_schema.sql` solo contiene índices de PK y FK en `driver` y `team`.
Con la aplicación parada y copia previa (`mariadb-dump --single-transaction <base> > antes_V010.sql`),
aplicar `V010__name_indexes.sql` sin `--force` sobre MariaDB 10.6. Añade los índices no únicos
`driver_name_season_idx` y `team_name_season_idx`, ambos `(name, season_id)`, para las búsquedas
por nombre con o sin temporada. Los mismos nombres están declarados en las entidades JPA.
No cambia datos; registra V010 en `schema_migration` después de crear ambos índices.
El DDL confirma implícitamente: si falla a medias, corregir la causa y repetir.
`V010__rollback.sql` quita solo esos índices y la marca; ambos scripts se pueden repetir.

Prueba aislada: `bash db/migration/test/run_v010.sh`, con Docker y `mariadb:10.6.22`, sin puertos
publicados ni conexiones a servidores existentes. Aplica, comprueba nombres y orden de columnas,
repite y revierte dos veces, conservando las claves originales y las otras marcas.
La base desechable de CI para `ProductionSchemaTest` debe aplicar también V010 después de V008.
