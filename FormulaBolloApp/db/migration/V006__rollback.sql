-- =============================================================================
-- V006: vuelta atrás de la revocación de sesiones (MariaDB 10.6)
-- Ejecutar a mano con la aplicación parada y el backend anterior al reabrirla.
-- Conserva las cuentas, pero pierde las versiones: los tokens revocados podrían
-- volver a ser válidos si aún no han caducado.
-- Se puede repetir. No usar --force: detenerse ante cualquier error.
-- =============================================================================
SET NAMES utf8mb4;

ALTER TABLE account DROP COLUMN IF EXISTS token_version;
CREATE TABLE IF NOT EXISTS schema_migration (
    version VARCHAR(20) NOT NULL PRIMARY KEY,
    applied_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
DELETE FROM schema_migration WHERE version = 'V006';
