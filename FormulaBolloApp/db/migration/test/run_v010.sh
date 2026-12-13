#!/usr/bin/env bash
set -euo pipefail

# Solo un contenedor NUEVO y desechable; nunca acepta una BD/servidor existente.
script_dir=$(cd -- "$(dirname -- "$0")" && pwd)
migration_dir="$script_dir/.."
container="formulabollo-v010-test-$$"
created=0
fail() { printf 'V010 ERROR: %s\n' "$*" >&2; exit 1; }
command -v docker >/dev/null 2>&1 || fail 'Docker no está disponible.'
docker info >/dev/null 2>&1 || fail 'Docker no está arrancado o no es accesible.'
cleanup() {
    local status=$?
    trap - EXIT
    if [[ "$created" == 1 ]]; then docker rm -f "$container" >/dev/null || status=1; fi
    if [[ "$status" == 0 ]]; then printf 'V010 OK\n'; fi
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
"${client[@]}" --execute='CREATE DATABASE v010_test;'
sql() { "${client[@]}" --database=v010_test "$@"; }
assert_equal() { [[ "$1" == "$2" ]] || fail "$3: esperado=$2, obtenido=$1"; }
assert_sql() { assert_equal "$(sql --execute="$3")" "$2" "$1"; }

# El esquema original solo tiene índices de PK y FK en driver y team.
sql < "$script_dir/production_schema.sql"
sql < "$migration_dir/V002__unique_keys.sql"
initial=$(sql --execute='SELECT * FROM schema_migration ORDER BY version;')
indexes() {
    sql --execute="SELECT table_name, index_name, non_unique,
        GROUP_CONCAT(column_name ORDER BY seq_in_index)
        FROM information_schema.statistics WHERE table_schema = 'v010_test'
        AND table_name IN ('driver', 'team') GROUP BY table_name, index_name, non_unique
        ORDER BY table_name, index_name;"
}
original_indexes=$(indexes)
verify_indexes() {
    local table
    for table in driver team; do
        assert_sql "Índice de $table con nombre y orden correctos" 'name,season_id' \
            "SELECT GROUP_CONCAT(column_name ORDER BY seq_in_index)
            FROM information_schema.statistics WHERE table_schema = 'v010_test'
            AND table_name = '$table' AND index_name = '${table}_name_season_idx' AND non_unique = 1;"
    done
    assert_sql 'Una sola marca V010' '1' "SELECT COUNT(*) FROM schema_migration WHERE version = 'V010';"
}
for cycle in 1 2; do
    sql < "$migration_dir/V010__name_indexes.sql"
    verify_indexes
    applied_indexes=$(indexes)
    sql < "$migration_dir/V010__name_indexes.sql"
    verify_indexes
    assert_equal "$(indexes)" "$applied_indexes" 'Repetir no cambia los índices'
    for rollback in 1 2; do
        sql < "$migration_dir/V010__rollback.sql"
        assert_equal "$(indexes)" "$original_indexes" 'Rollback conserva todos los índices originales'
        assert_equal "$(sql --execute='SELECT * FROM schema_migration ORDER BY version;')" "$initial" \
            'Rollback conserva las otras marcas'
    done
done
