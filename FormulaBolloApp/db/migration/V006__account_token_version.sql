-- =============================================================================
-- V006: revocación de sesiones por versión de cuenta (MariaDB 10.6)
-- NO destructiva. Ejecutar a mano con todas las escrituras paradas y copia previa:
--   mariadb-dump --single-transaction <bd> > antes_V006.sql
--   mariadb <bd> < V006__account_token_version.sql
-- No usar --force. El DDL confirma el ALTER por separado; si falla, corregir la
-- causa y repetir con la aplicación parada. Repetir conserva las versiones actuales.
-- Instalar este backend antes de reabrir las escrituras. Requiere permisos DDL;
-- el usuario de producción de la aplicación no los necesita.
-- Vuelta atrás: V006__rollback.sql (pierde las revocaciones de sesión).
-- V001 NO se ejecuta sobre el esquema actual de producción.
-- =============================================================================
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS schema_migration (
    version VARCHAR(20) NOT NULL PRIMARY KEY,
    applied_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
ALTER TABLE account ADD COLUMN IF NOT EXISTS token_version INT NOT NULL DEFAULT 0;

START TRANSACTION;
INSERT IGNORE INTO schema_migration (version) VALUES ('V006');
COMMIT;
