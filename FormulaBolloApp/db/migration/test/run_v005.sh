#!/usr/bin/env bash
set -euo pipefail

# Solo un contenedor NUEVO y desechable; nunca acepta una BD/servidor existente.
script_dir=$(cd -- "$(dirname -- "$0")" && pwd)
migration_dir="$script_dir/.."
container="formulabollo-v005-test-$$"
created=0
fail() { printf 'V005 ERROR: %s\n' "$*" >&2; exit 1; }
command -v docker >/dev/null 2>&1 || fail 'Docker no está disponible.'
docker info >/dev/null 2>&1 || fail 'Docker no está arrancado o no es accesible.'
cleanup() {
    local status=$?
    trap - EXIT
    if [[ "$created" == 1 ]]; then docker rm -f "$container" >/dev/null || status=1; fi
    if [[ "$status" == 0 ]]; then printf 'V005 OK\n'; fi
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
"${client[@]}" --execute='CREATE DATABASE v005_test;'
sql() { "${client[@]}" --database=v005_test "$@"; }
assert_equal() { [[ "$1" == "$2" ]] || fail "$3: esperado=$2, obtenido=$1"; }
sql < "$script_dir/production_schema.sql"
sql < "$migration_dir/V002__unique_keys.sql"
sql < "$migration_dir/V003__unique_keys.sql"
initial=$(sql --execute='SHOW CREATE TABLE account;')
sql --execute="INSERT INTO account (username, password, admin, email) VALUES
    ('Anterior', 'hash', 0, 'anterior@example.test'), ('Admin', 'hash', 1, 'admin@example.test');"
sql < "$migration_dir/V005__email_confirmation_and_account_deletion.sql"
assert_equal "$(sql --execute='SELECT SUM(email_confirmed), COUNT(deleted_at) FROM account;')" $'2\t0' 'Cuentas anteriores confirmadas'
sql --execute="INSERT INTO account (username, password, admin, email) VALUES ('Nueva', 'hash', 0, 'nueva@example.test');"
assert_equal "$(sql --execute="SELECT email_confirmed FROM account WHERE username = 'Nueva';")" '0' 'Cuenta nueva sin confirmar'
sql < "$migration_dir/V005__email_confirmation_and_account_deletion.sql"
assert_equal "$(sql --execute='SELECT SUM(email_confirmed), COUNT(deleted_at) FROM account;')" $'2\t0' 'Repetir no confirma cuentas nuevas'
sql < "$migration_dir/V005__rollback.sql"
sql < "$migration_dir/V005__rollback.sql"
after=$(sql --execute='SHOW CREATE TABLE account;' | sed -E 's/ AUTO_INCREMENT=[0-9]+//g')
initial=$(printf '%s\n' "$initial" | sed -E 's/ AUTO_INCREMENT=[0-9]+//g')
assert_equal "$after" "$initial" 'Rollback limpio y repetible'
assert_equal "$(sql --execute='SELECT COUNT(*) FROM account;')" '3' 'Rollback conserva cuentas'
assert_equal "$(sql --execute="SELECT COUNT(*) FROM schema_migration WHERE version = 'V005';")" '0' 'Rollback elimina la marca'
