-- =============================================================================
-- V008: vuelta atrás de los precios Fantasy manuales protegidos (MariaDB 10.6)
-- Ejecutar a mano con la aplicación parada y el backend y frontend anteriores
-- al reabrirla. Conserva los precios, pero pierde sus marcas de origen manual:
-- un cierre posterior podrá regenerarlos todos.
-- Se puede repetir. No usar --force: detenerse ante cualquier error.
-- =============================================================================
SET NAMES utf8mb4;

ALTER TABLE fantasy_price_driver DROP COLUMN IF EXISTS manual;
ALTER TABLE fantasy_price_team DROP COLUMN IF EXISTS manual;
CREATE TABLE IF NOT EXISTS schema_migration (
    version VARCHAR(20) NOT NULL PRIMARY KEY,
    applied_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
DELETE FROM schema_migration WHERE version = 'V008';
