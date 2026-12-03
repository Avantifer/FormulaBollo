#!/usr/bin/env bash
set -euo pipefail

# Solo un contenedor NUEVO y desechable; nunca acepta una BD/servidor existente.
script_dir=$(cd -- "$(dirname -- "$0")" && pwd)
migration_dir="$script_dir/.."
container="formulabollo-v009-test-$$"
created=0
fail() { printf 'V009 ERROR: %s\n' "$*" >&2; exit 1; }
command -v docker >/dev/null 2>&1 || fail 'Docker no está disponible.'
docker info >/dev/null 2>&1 || fail 'Docker no está arrancado o no es accesible.'
cleanup() {
    local status=$?
    trap - EXIT
    if [[ "$created" == 1 ]]; then docker rm -f "$container" >/dev/null || status=1; fi
    if [[ "$status" == 0 ]]; then printf 'V009 OK\n'; fi
    exit "$status"
}
trap cleanup EXIT

docker run --detach --name "$container" --env MARIADB_ALLOW_EMPTY_ROOT_PASSWORD=1 \
    mariadb:10.6.22 >/dev/null
created=1
for attempt in {1..60}; do
    if docker exec "$container" mariadb-admin --no-defaults --user=root --protocol=TCP --host=127.0.0.1 ping --silent >/dev/null 2>&1; then break; fi
    if [[ "$attempt" == 60 ]]; then fail 'MariaDB no arrancó en 60 segundos.'; fi
    sleep 1
done
client=(docker exec -i "$container" mariadb --no-defaults --user=root
    --default-character-set=utf8mb4 --batch --skip-column-names --raw)
"${client[@]}" --execute='CREATE DATABASE v009_test;'
sql() { "${client[@]}" --database=v009_test "$@"; }
assert_equal() { [[ "$1" == "$2" ]] || fail "$3: esperado=$2, obtenido=$1"; }
assert_sql() { assert_equal "$(sql --execute="$3")" "$2" "$1"; }
expect_error() {
    local code=$1 message=$2 output
    shift 2
    if output=$("$@" 2>&1); then fail "Se esperaba ERROR $code: $message"; fi
    [[ "$output" == *"ERROR $code ("* && "$output" == *"$message"* ]] || fail "Fallo distinto del esperado: $output"
}
snapshot() { sql --execute='SELECT * FROM fantasy_price_team ORDER BY id;'; }
backup_snapshot() { sql --execute='SELECT * FROM v009_fantasy_price_team_backup ORDER BY id;'; }
other_snapshot() {
    local table
    for table in account season race team driver fantasy_price_driver; do
        sql --execute="SELECT * FROM $table ORDER BY id;"
    done
}
versions() { sql --execute='SELECT * FROM schema_migration ORDER BY version;'; }

sql < "$script_dir/production_schema.sql"
sql < "$migration_dir/V002__unique_keys.sql"
sql < "$migration_dir/V003__unique_keys.sql"
sql < "$migration_dir/V005__email_confirmation_and_account_deletion.sql"
sql < "$migration_dir/V006__account_token_version.sql"
sql < "$migration_dir/V007__confirmation_resends.sql"
sql < "$migration_dir/V008__manual_fantasy_prices.sql"
# Los ids de temporada no coinciden con sus números.
sql --execute="INSERT INTO season (id, number, name, year) VALUES
    (10, 1, 'Primera', '2024'), (20, 2, 'Segunda', '2025'), (30, 3, 'Tercera', '2026');
    INSERT INTO race (id, name, date_start, flag_image, circuit_image, finished, season_id) VALUES
    (3, 'Carrera antigua', '2024-01-01', '', '', 1, 10),
    (20, 'Otra temporada', '2025-01-01', '', '', 1, 20),
    (51, 'Primera carrera', '2026-01-01', '', '', 0, 30),
    (52, 'Segunda carrera', '2026-01-02', '', '', 0, 30);
    INSERT INTO team (id, name, season_id) VALUES
    (1, 'Equipo antiguo', 10), (2, 'Equipo segunda', 20), (99, 'Otro equipo', 30),
    (31, 'Equipo 1', 30), (32, 'Equipo 2', 30), (33, 'Equipo 3', 30),
    (34, 'Equipo 4', 30), (35, 'Equipo 5', 30), (36, 'Equipo 6', 30),
    (37, 'Equipo 7', 30), (38, 'Equipo 8', 30), (39, 'Equipo 9', 30), (40, 'Equipo 10', 30);
    INSERT INTO fantasy_price_team (id, race_id, team_id, price, manual) VALUES
    (1, 3, 31, 1000001, 0), (2, 3, 32, 1000002, 1), (3, 3, 33, 1000003, 0),
    (4, 3, 34, 1000004, 1), (5, 3, 35, 1000005, 0), (6, 3, 36, 1000006, 1),
    (7, 3, 37, 1000007, 0), (8, 3, 38, 1000008, 1), (9, 3, 39, 1000009, 0),
    (10, 3, 40, 1000010, 1), (101, 3, 1, 2000001, 1), (102, 3, 2, 2000002, 0),
    (103, 51, 99, 2000003, 1), (104, 52, 31, 2000004, 0),
    (105, 20, 32, 2000005, 1), (106, 3, NULL, 2000006, 0);
    INSERT INTO driver (id, name, number, season_id) VALUES (1, 'Piloto', 1, 10);
    INSERT INTO fantasy_price_driver (id, race_id, driver_id, price, manual) VALUES (1, 3, 1, 3000000, 1);"
initial=$(snapshot)
others=$(other_snapshot)
initial_versions=$(versions)
targets=$(sql --execute='SELECT * FROM fantasy_price_team WHERE id BETWEEN 1 AND 10 ORDER BY id;')
unrelated=$(sql --execute='SELECT * FROM fantasy_price_team WHERE id >= 101 ORDER BY id;')
payload=$(sql --execute='SELECT id, team_id, price, manual FROM fantasy_price_team ORDER BY id;')
assert_no_ddl() {
    assert_sql 'El rechazo no crea el respaldo' '0' \
        "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = 'v009_test'
        AND table_name = 'v009_fantasy_price_team_backup';"
    assert_equal "$(versions)" "$initial_versions" 'El rechazo conserva las marcas'
}
guard_failure() {
    local wrong=$1 right=$2 before output
    before=$(snapshot)
    if output=$(sed -e "s/SET @wrong_race = 3;/SET @wrong_race = $wrong;/" \
        -e "s/SET @right_race = 51;/SET @right_race = $right;/" \
        "$migration_dir/V009__move_misplaced_team_prices.sql" | sql 2>&1); then
        fail "Guardia aceptó $wrong/$right"
    fi
    [[ "$output" == *'ERROR 1644 (45000)'* && "$output" == *'V009: carreras'* ]] || fail "Fallo distinto de la guardia: $output"
    assert_equal "$(snapshot)" "$before" 'Guardia conserva todos los precios'
    assert_equal "$(other_snapshot)" "$others" 'Guardia conserva las otras tablas'
    assert_no_ddl
}
guard_failure 999 51
guard_failure 3 999
guard_failure 20 51
guard_failure 3 20
guard_failure 51 3

sql --execute='INSERT INTO fantasy_price_team (id, race_id, team_id, price) VALUES (200, 51, 35, 9000000);'
conflicting=$(snapshot)
expect_error 1644 'V009: el destino ya tiene precios' sql < "$migration_dir/V009__move_misplaced_team_prices.sql"
assert_equal "$(snapshot)" "$conflicting" 'Conflicto no mueve ninguna fila'
assert_no_ddl
sql --execute='DELETE FROM fantasy_price_team WHERE id = 200;'

preview=$(sql < "$migration_dir/V009__move_misplaced_team_prices.sql")
assert_equal "$preview" "$targets" 'Se muestran las diez filas originales completas'
assert_equal "$(backup_snapshot)" "$targets" 'Respaldo completo, incluidas las marcas manuales'
assert_sql 'Solo se trasladan los diez precios de la temporada destino' '10' \
    'SELECT COUNT(*) FROM fantasy_price_team WHERE id BETWEEN 1 AND 10 AND race_id = 51;'
assert_equal "$(sql --execute='SELECT id, team_id, price, manual FROM fantasy_price_team ORDER BY id;')" \
    "$payload" 'El traslado solo cambia race_id'
assert_equal "$(sql --execute='SELECT * FROM fantasy_price_team WHERE id >= 101 ORDER BY id;')" \
    "$unrelated" 'Precios ajenos y equipos de la temporada original intactos'
assert_equal "$(other_snapshot)" "$others" 'El traslado conserva las otras tablas'
assert_sql 'Una única marca V009' '1' "SELECT COUNT(*) FROM schema_migration WHERE version = 'V009';"
moved=$(snapshot)
moved_versions=$(versions)
sql < "$migration_dir/V009__move_misplaced_team_prices.sql" > /dev/null
assert_equal "$(snapshot)" "$moved" 'Segundo traslado sin cambios'
assert_equal "$(backup_snapshot)" "$targets" 'Segundo traslado conserva el respaldo'
assert_equal "$(versions)" "$moved_versions" 'Segundo traslado conserva las marcas'

sql < "$migration_dir/V009__rollback.sql"
assert_equal "$(snapshot)" "$initial" 'Rollback restaura todos los precios originales'
assert_equal "$(versions)" "$initial_versions" 'Rollback elimina solo V009'
sql < "$migration_dir/V009__rollback.sql"
assert_equal "$(snapshot)" "$initial" 'Segundo rollback sin cambios'
assert_equal "$(backup_snapshot)" "$targets" 'Rollback conserva el respaldo'

# Un conflicto en una sola fila debe impedir cualquier restauración parcial.
sql < "$migration_dir/V009__move_misplaced_team_prices.sql" > /dev/null
rollback_failure() {
    local code=$1 message=$2 before
    before=$(snapshot)
    expect_error "$code" "$message" sql < "$migration_dir/V009__rollback.sql"
    assert_equal "$(snapshot)" "$before" 'Rollback rechazado conserva todas las filas'
    assert_equal "$(versions)" "$moved_versions" 'Rollback rechazado conserva la marca'
    assert_equal "$(backup_snapshot)" "$targets" 'Rollback rechazado conserva el respaldo'
}
# La fecha de la nueva marca puede diferir de la primera aplicación.
moved_versions=$(versions)
sql --execute='UPDATE fantasy_price_team SET price = price + 1 WHERE id = 10;'
rollback_failure 1644 'V009 rollback: una fila respaldada'
sql --execute='UPDATE fantasy_price_team SET price = price - 1 WHERE id = 10;
    UPDATE fantasy_price_team SET team_id = 1 WHERE id = 10;'
rollback_failure 1644 'V009 rollback: una fila respaldada'
sql --execute='UPDATE fantasy_price_team SET team_id = 40, race_id = 52 WHERE id = 10;'
rollback_failure 1644 'V009 rollback: una fila respaldada'
sql --execute='UPDATE fantasy_price_team SET race_id = 51 WHERE id = 10;
    DELETE FROM fantasy_price_team WHERE id = 10;'
rollback_failure 1644 'V009 rollback: una fila respaldada'
sql --execute='INSERT INTO fantasy_price_team (id, team_id, race_id, price, manual)
    SELECT id, team_id, 51, price, manual
    FROM v009_fantasy_price_team_backup WHERE id = 10;
    INSERT INTO fantasy_price_team (id, race_id, team_id, price) VALUES (200, 3, 40, 9000000);'
rollback_failure 1062 'fantasy_price_team_race_team_un'
sql --execute='DELETE FROM fantasy_price_team WHERE id = 200;'
sql < "$migration_dir/V009__rollback.sql"
assert_equal "$(snapshot)" "$initial" 'Restauración completa tras resolver los conflictos'
assert_equal "$(other_snapshot)" "$others" 'Los rechazos y rollback conservan las otras tablas'

# No sobrescribir un respaldo antiguo si los precios cambiaron tras restaurarlos.
sql --execute='UPDATE fantasy_price_team SET price = price + 1 WHERE id = 10;'
changed=$(snapshot)
expect_error 1644 'V009: una fila candidata difiere' sql < "$migration_dir/V009__move_misplaced_team_prices.sql"
assert_equal "$(snapshot)" "$changed" 'Reaplicación rechazada sin traslados parciales'
assert_equal "$(backup_snapshot)" "$targets" 'Reaplicación rechazada conserva el respaldo original'
assert_equal "$(versions)" "$initial_versions" 'Reaplicación rechazada no registra V009'
sql --execute='UPDATE fantasy_price_team SET price = price - 1 WHERE id = 10;'

# También admite una instalación sin ninguna fila que trasladar ni respaldar.
sql --execute='DELETE FROM fantasy_price_team WHERE id BETWEEN 1 AND 10;
    DROP TABLE v009_fantasy_price_team_backup;'
empty=$(snapshot)
sql < "$migration_dir/V009__move_misplaced_team_prices.sql" > /dev/null
sql < "$migration_dir/V009__move_misplaced_team_prices.sql" > /dev/null
assert_equal "$(snapshot)" "$empty" 'Sin candidatas no cambia los precios'
assert_sql 'Respaldo vacío sin candidatas' '0' 'SELECT COUNT(*) FROM v009_fantasy_price_team_backup;'
assert_sql 'Sin candidatas también registra V009 una sola vez' '1' \
    "SELECT COUNT(*) FROM schema_migration WHERE version = 'V009';"
sql < "$migration_dir/V009__rollback.sql"
sql < "$migration_dir/V009__rollback.sql"
assert_equal "$(snapshot)" "$empty" 'Rollback vacío repetible'
assert_equal "$(versions)" "$initial_versions" 'Rollback vacío elimina solo V009'
