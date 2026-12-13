-- =============================================================================
-- V010: índices de búsqueda por nombre y temporada (MariaDB 10.6)
-- Ejecutar con la aplicación parada y copia previa. No usar --force.
-- No modifica filas. El DDL confirma implícitamente: ante un fallo parcial,
-- corregir la causa y repetir; la marca solo se registra tras crear ambos índices.
-- Vuelta atrás: V010__rollback.sql. Repetir conserva los índices y la marca.
-- =============================================================================
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS schema_migration (
    version VARCHAR(20) NOT NULL PRIMARY KEY,
    applied_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

ALTER TABLE driver ADD INDEX IF NOT EXISTS driver_name_season_idx (name, season_id);
ALTER TABLE team ADD INDEX IF NOT EXISTS team_name_season_idx (name, season_id);
INSERT IGNORE INTO schema_migration (version) VALUES ('V010');
