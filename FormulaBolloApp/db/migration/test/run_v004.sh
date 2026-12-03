#!/usr/bin/env bash
set -euo pipefail

# Solo un contenedor NUEVO y desechable; nunca acepta una BD/servidor existente.
script_dir=$(cd -- "$(dirname -- "$0")" && pwd)
migration_dir="$script_dir/.."
container="formulabollo-v004-test-$$"
created=0
fail() { printf 'V004 ERROR: %s\n' "$*" >&2; exit 1; }
command -v docker >/dev/null 2>&1 || fail 'Docker no está disponible.'
docker info >/dev/null 2>&1 || fail 'Docker no está arrancado o no es accesible.'
cleanup() {
    local status=$?
    trap - EXIT
    if [[ "$created" == 1 ]]; then
        docker rm -f "$container" >/dev/null || status=1
    fi
    if [[ "$status" == 0 ]]; then printf 'V004 OK\n'; fi
    exit "$status"
}
trap cleanup EXIT
docker run --detach --name "$container" --env MARIADB_ALLOW_EMPTY_ROOT_PASSWORD=1 \
    mariadb:10.6.22 >/dev/null
created=1
for attempt in {1..60}; do
    # El servidor temporal de arranque no escucha por TCP.
    if docker exec "$container" mariadb-admin --no-defaults --user=root --protocol=TCP --host=127.0.0.1 ping --silent >/dev/null 2>&1; then break; fi
    if [[ "$attempt" == 60 ]]; then fail 'MariaDB no arrancó en 60 segundos.'; fi
    sleep 1
done
client=(docker exec -i "$container" mariadb --no-defaults --user=root
    --default-character-set=utf8mb4 --batch --skip-column-names --raw)
"${client[@]}" --execute='CREATE DATABASE v004_test;'
sql() { "${client[@]}" --database=v004_test "$@"; }
sql < "$script_dir/production_schema.sql"
sql < "$script_dir/v004_before.sql"
# Comprobar también las claves únicas que existen después de V002/V003.
sql < "$migration_dir/V002__unique_keys.sql"
sql < "$migration_dir/V003__unique_keys.sql"
sql < "$migration_dir/V005__email_confirmation_and_account_deletion.sql"
sql < "$migration_dir/V006__account_token_version.sql"
assert_equal() {
    if [[ "$1" != "$2" ]]; then
        printf 'V004 ERROR: %s\nEsperado:\n%s\nObtenido:\n%s\n' "$3" "$2" "$1" >&2
        exit 1
    fi
}
assert_sql() { assert_equal "$(sql --execute="$3")" "$2" "$1"; }
snapshot() {
    sql --execute='SELECT * FROM result ORDER BY id; SELECT * FROM sprint ORDER BY id;'
}
other_snapshot() {
    local table
    for table in driver race season team penalty fantasy_points_driver fantasy_points_team fantasy_price_driver fantasy_price_team; do
        sql --execute="SELECT * FROM $table ORDER BY id;"
    done
}
backup_snapshot() {
    sql --execute='SELECT * FROM v004_result_backup ORDER BY id; SELECT * FROM v004_sprint_backup ORDER BY id;'
}
initial=$(snapshot)
others=$(other_snapshot)
guard_failure() {
    local driver_a=$1 driver_b=$2 output
    # Cambiar solo las variables, conservando el resto del script bajo prueba.
    if output=$(sed -e "s/SET @driver_a = 45;/SET @driver_a = $driver_a;/" \
        -e "s/SET @driver_b = 62;/SET @driver_b = $driver_b;/" \
        "$migration_dir/V004__remove_non_participants.sql" | sql 2>&1); then
        fail "Guardia aceptó $driver_a/$driver_b"
    fi
    [[ "$output" == *'ERROR 1644 (45000)'* ]] || fail "Fallo distinto de la guardia: $output"
    assert_equal "$(snapshot)" "$initial" 'Guardia conserva todas las filas'
    assert_equal "$(other_snapshot)" "$others" 'Guardia conserva las otras tablas'
    assert_sql 'Guardia no crea backups' '0' \
        "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='v004_test' AND table_name IN ('v004_result_backup','v004_sprint_backup');"
}
guard_failure 45 45
guard_failure 45 999
guard_failure 999 62
guard_failure 45 80
guard_failure 45 77

preview=$(sql < "$migration_dir/V004__remove_non_participants.sql")
[[ -n "$preview" ]] || fail 'No se mostraron las filas respaldadas.'
assert_sql 'Resultados eliminados en ambas direcciones; pole/fastlap cuentan' '12,21,31,52,61,82' \
    'SELECT GROUP_CONCAT(id ORDER BY id) FROM v004_result_backup;'
assert_sql 'Sprint como única evidencia, en ambas direcciones' '112,121,131,182' \
    'SELECT GROUP_CONCAT(id ORDER BY id) FROM v004_sprint_backup;'
assert_sql 'Resultados restantes exactos; ni otros pilotos ni otra temporada' \
    '11,13,22,32,41,42,51,62,71,72,81,91,101,102,201,202' \
    'SELECT GROUP_CONCAT(id ORDER BY id) FROM result;'
assert_sql 'Sprints restantes exactos' '111,122,132,141,142,181' \
    'SELECT GROUP_CONCAT(id ORDER BY id) FROM sprint;'
assert_equal "$(other_snapshot)" "$others" 'Sanciones, puntos, precios y demás tablas intactos'
backups=$(backup_snapshot)
remaining=$(snapshot)
sql < "$migration_dir/V004__remove_non_participants.sql" > /dev/null
assert_equal "$(snapshot)" "$remaining" 'Segundo intento no elimina nada'
assert_equal "$(backup_snapshot)" "$backups" 'Segundo intento conserva el primer backup'

sql < "$migration_dir/V004__rollback.sql"
assert_equal "$(snapshot)" "$initial" 'Rollback restaura exactamente las filas originales'
assert_equal "$(other_snapshot)" "$others" 'Rollback conserva el resto'
sql < "$migration_dir/V004__rollback.sql"
assert_equal "$(snapshot)" "$initial" 'Segundo rollback no duplica filas'
assert_equal "$(backup_snapshot)" "$backups" 'Rollback conserva el respaldo'
