-- =============================================================================
-- V007: vuelta atrás del límite de reenvíos de confirmación (MariaDB 10.6)
-- Ejecutar a mano con la aplicación parada y el backend anterior al reabrirla.
-- Conserva las cuentas, pero pierde los contadores: las cuentas sin confirmar
-- podrían volver a recibir reenvíos por encima del límite de por vida.
-- Se puede repetir. No usar --force: detenerse ante cualquier error.
-- =============================================================================
SET NAMES utf8mb4;

ALTER TABLE account DROP COLUMN IF EXISTS confirmation_resends;
CREATE TABLE IF NOT EXISTS schema_migration (
    version VARCHAR(20) NOT NULL PRIMARY KEY,
    applied_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
DELETE FROM schema_migration WHERE version = 'V007';
