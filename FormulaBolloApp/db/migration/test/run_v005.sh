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

# Una cuenta con elecciones se anonimiza; el rollback no debe revivirla al reaplicar.
sql < "$migration_dir/V005__email_confirmation_and_account_deletion.sql"
sql --execute="INSERT INTO fantasy_election (id, account_id)
    SELECT 1, id FROM account WHERE username = 'Anterior';
    UPDATE account SET username = CONCAT('~', id),
        email = CONCAT('~', id, '@deleted_account.invalid'), email_confirmed = 0,
        deleted_at = '2026-01-01 12:00:00' WHERE username = 'Anterior';
    INSERT INTO account (id, username, password, admin, email) VALUES
        (101, '~101', 'hash', 0, '~101@deleted.invalid'),
        (102, '~102', 'hash', 0, '~999@deleted_account.invalid'),
        (103, 'Viva', 'hash', 0, '~103@deleted_account.invalid'),
        (104, '~104', 'hash', 0, '~104@DELETED_ACCOUNT.invalid');"
elections=$(sql --execute='SELECT * FROM fantasy_election ORDER BY id;')
sql < "$migration_dir/V005__rollback.sql"
sql < "$migration_dir/V005__email_confirmation_and_account_deletion.sql"
deleted_query='SELECT a.email_confirmed, a.deleted_at IS NOT NULL FROM account a
    JOIN fantasy_election e ON e.account_id = a.id WHERE e.id = 1;'
assert_equal "$(sql --execute="$deleted_query")" $'0\t1' 'Reaplicar recupera la eliminación sin confirmar'
assert_equal "$(sql --execute='SELECT SUM(email_confirmed), COUNT(deleted_at) FROM account WHERE id >= 101;')" \
    $'4\t0' 'Las cuentas parecidas siguen vivas y confirmadas'
# Con la marca V005 presente también debe reparar el estado de una cuenta anónima.
sql --execute='UPDATE account a JOIN fantasy_election e ON e.account_id = a.id
    SET a.email_confirmed = 1, a.deleted_at = NULL WHERE e.id = 1;'
sql < "$migration_dir/V005__email_confirmation_and_account_deletion.sql"
assert_equal "$(sql --execute="$deleted_query")" $'0\t1' 'Cada ejecución recupera las cuentas anónimas'
deleted_at=$(sql --execute='SELECT a.deleted_at FROM account a
    JOIN fantasy_election e ON e.account_id = a.id WHERE e.id = 1;')
sql --execute='SELECT SLEEP(1);' > /dev/null
sql < "$migration_dir/V005__email_confirmation_and_account_deletion.sql"
assert_equal "$(sql --execute='SELECT a.deleted_at FROM account a
    JOIN fantasy_election e ON e.account_id = a.id WHERE e.id = 1;')" "$deleted_at" \
    'Repetir conserva la fecha de eliminación existente'
assert_equal "$(sql --execute='SELECT * FROM fantasy_election ORDER BY id;')" "$elections" \
    'Rollback y reaplicación conservan los datos de la cuenta'
