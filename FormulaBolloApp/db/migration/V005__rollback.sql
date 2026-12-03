-- =============================================================================
-- V005: vuelta atrás de confirmación y eliminación de cuentas (MariaDB 10.6)
-- Ejecutar a mano con la aplicación parada. Conserva las cuentas y elecciones,
-- pero pierde las confirmaciones y fechas de eliminación; no deshace la anonimización.
-- Reaplicar V005 reconoce ~<id> y ~<id>@deleted_account.invalid exactos y los deja
-- eliminados y sin confirmar, con una nueva fecha porque la original se pierde.
-- Se puede repetir. No usar --force: detenerse ante cualquier error.
-- =============================================================================
SET NAMES utf8mb4;

ALTER TABLE account DROP COLUMN IF EXISTS email_confirmed;
ALTER TABLE account DROP COLUMN IF EXISTS deleted_at;
CREATE TABLE IF NOT EXISTS schema_migration (
    version VARCHAR(20) NOT NULL PRIMARY KEY,
    applied_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
DELETE FROM schema_migration WHERE version = 'V005';
