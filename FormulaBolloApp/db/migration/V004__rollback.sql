-- =============================================================================
-- V004: restaurar exactamente los respaldos (MariaDB 10.6), con la app parada.
-- No usar --force. Conserva los backups y admite repetición sin duplicar filas.
-- Si un id ya existe con otros datos, aborta sin sobrescribirlo. Un conflicto
-- de otra clave (race_id, driver_id) también revierte toda la restauración.
-- Usar con el mismo esquema de columnas que cuando se hizo el respaldo.
-- =============================================================================
SET NAMES utf8mb4;
DELIMITER //
BEGIN NOT ATOMIC
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
        ROLLBACK;
        RESIGNAL;
    END;

    START TRANSACTION;
    IF EXISTS (
        SELECT 1 FROM result r JOIN v004_result_backup b ON b.id = r.id
        WHERE NOT (r.race_id <=> b.race_id) OR NOT (r.driver_id <=> b.driver_id)
           OR NOT (r.position_id <=> b.position_id) OR NOT (r.pole <=> b.pole)
           OR NOT (r.fastlap <=> b.fastlap)
    ) OR EXISTS (
        SELECT 1 FROM sprint sp JOIN v004_sprint_backup b ON b.id = sp.id
        WHERE NOT (sp.race_id <=> b.race_id) OR NOT (sp.driver_id <=> b.driver_id)
           OR NOT (sp.position_id <=> b.position_id)
    ) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'V004 rollback: un id respaldado ya existe con datos diferentes';
    END IF;

    INSERT INTO result
    SELECT b.* FROM v004_result_backup b
    WHERE NOT EXISTS (SELECT 1 FROM result r WHERE r.id = b.id);
    INSERT INTO sprint
    SELECT b.* FROM v004_sprint_backup b
    WHERE NOT EXISTS (SELECT 1 FROM sprint sp WHERE sp.id = b.id);
    COMMIT;
END//
DELIMITER ;
