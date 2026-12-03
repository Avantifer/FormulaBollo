-- =============================================================================
-- V008: precios Fantasy manuales protegidos (MariaDB 10.6)
-- NO destructiva. Ejecutar a mano con todas las escrituras paradas y copia previa:
--   mariadb-dump --single-transaction <bd> > antes_V008.sql
--   mariadb <bd> < V008__manual_fantasy_prices.sql
-- No usar --force. El DDL confirma cada ALTER por separado; si falla, corregir la
-- causa y repetir con la aplicación parada. Repetir conserva las marcas actuales.
-- Instalar backend y frontend juntos antes de reabrir las escrituras. Requiere
-- permisos DDL; el usuario de producción de la aplicación no los necesita.
-- Las filas previas son automáticas: no se puede inferir su origen manual.
-- Vuelta atrás: V008__rollback.sql (pierde las marcas de precios manuales).
-- V001 NO se ejecuta sobre el esquema actual de producción.
-- =============================================================================
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS schema_migration (
    version VARCHAR(20) NOT NULL PRIMARY KEY,
    applied_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
ALTER TABLE fantasy_price_driver ADD COLUMN IF NOT EXISTS manual BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE fantasy_price_team ADD COLUMN IF NOT EXISTS manual BOOLEAN NOT NULL DEFAULT FALSE;

START TRANSACTION;
INSERT IGNORE INTO schema_migration (version) VALUES ('V008');
COMMIT;
