-- =============================================================================
-- V010: retirar índices por nombre y temporada (MariaDB 10.6)
-- Ejecutar con la aplicación parada. No usar --force. Conserva todas las filas
-- y los índices de las FK. El DDL confirma implícitamente; se puede repetir.
-- =============================================================================
SET NAMES utf8mb4;

ALTER TABLE driver DROP INDEX IF EXISTS driver_name_season_idx;
ALTER TABLE team DROP INDEX IF EXISTS team_name_season_idx;
DELETE FROM schema_migration WHERE version = 'V010';
