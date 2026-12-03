-- =============================================================================
-- V005: confirmación de correo y eliminación de cuentas (MariaDB 10.6)
-- NO destructiva. Ejecutar a mano con todas las escrituras paradas y copia previa:
--   mariadb-dump --single-transaction <bd> > antes_V005.sql
--   mariadb <bd> < V005__email_confirmation_and_account_deletion.sql
-- No usar --force. El DDL confirma cada ALTER por separado; si falla, corregir la
-- causa y repetir con la aplicación parada. La marca y el relleno se confirman juntos.
-- Solo la primera ejecución confirma las cuentas existentes; repetir no confirma
-- registros posteriores. Instalar este backend antes de reabrir las escrituras.
-- Cada ejecución deja sin confirmar y eliminadas las cuentas cuyo usuario y correo
-- coinciden exactamente con ~<id> y ~<id>@deleted_account.invalid. Conserva su fecha
-- si ya existe; tras un rollback la recupera con la fecha de reaplicación.
-- Vuelta atrás: V005__rollback.sql (pierde confirmaciones y fechas de eliminación).
-- V001 NO se ejecuta sobre el esquema actual de producción.
-- =============================================================================
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS schema_migration (
    version VARCHAR(20) NOT NULL PRIMARY KEY,
    applied_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
ALTER TABLE account ADD COLUMN IF NOT EXISTS email_confirmed TINYINT(1) NOT NULL DEFAULT 0;
ALTER TABLE account ADD COLUMN IF NOT EXISTS deleted_at DATETIME NULL;

START TRANSACTION;
UPDATE account SET email_confirmed = 1
WHERE NOT EXISTS (SELECT 1 FROM schema_migration WHERE version = 'V005');
UPDATE account SET email_confirmed = 0, deleted_at = COALESCE(deleted_at, CURRENT_TIMESTAMP)
WHERE BINARY username = BINARY CONCAT('~', id)
  AND BINARY email = BINARY CONCAT('~', id, '@deleted_account.invalid');
INSERT IGNORE INTO schema_migration (version) VALUES ('V005');
COMMIT;
