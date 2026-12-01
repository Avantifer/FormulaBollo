-- =============================================================================
-- V004: limpieza manual de no participantes de la temporada número 3 (MariaDB 10.6)
-- Parar todas las escrituras y hacer copia de seguridad antes de ejecutar.
-- Editar SOLO estos dos ids. No usar --force. No registra schema_migration.
-- Respalda las filas completas antes de mostrarlas y borrarlas en una transacción.
-- Los backups persistentes se conservan al repetir y tras V004__rollback.sql.
-- =============================================================================
SET @driver_a = 45;
SET @driver_b = 62;
SET NAMES utf8mb4;

-- Fallar ANTES de cualquier DDL persistente si no es la pareja esperada.
DELIMITER //
BEGIN NOT ATOMIC
    IF NOT EXISTS (
        SELECT 1 FROM driver a
        JOIN driver b ON b.id = @driver_b
        JOIN season sa ON sa.id = a.season_id AND sa.number = 3
        JOIN season sb ON sb.id = b.season_id AND sb.number = 3
        WHERE a.id = @driver_a AND a.id <> b.id AND BINARY a.name = BINARY b.name
    ) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'V004: ids distintos, existentes, de temporada 3 y con el mismo nombre son obligatorios';
    END IF;
END//
DELIMITER ;

-- LIKE conserva todas las columnas y la PK; nunca vaciar ni reemplazar el respaldo.
-- Este DDL hace commit implícito. Un fallo posterior puede dejar backups vacíos,
-- pero los INSERT y DELETE siguientes se confirman o revierten juntos.
CREATE TABLE IF NOT EXISTS v004_result_backup LIKE result;
CREATE TABLE IF NOT EXISTS v004_sprint_backup LIKE sprint;

DELIMITER //
BEGIN NOT ATOMIC
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
        ROLLBACK;
        RESIGNAL;
    END;

    START TRANSACTION;
    CREATE TEMPORARY TABLE v004_non_participants (
        race_id BIGINT NOT NULL,
        driver_id BIGINT NOT NULL,
        PRIMARY KEY (race_id, driver_id)
    );
    -- Evidencia de TODO el fin de semana. Sprint no tiene pole/fastlap.
    INSERT INTO v004_non_participants (race_id, driver_id)
    SELECT weekend.id, pair.driver_id
    FROM race weekend
    JOIN season s ON s.id = weekend.season_id AND s.number = 3
    CROSS JOIN (
        SELECT @driver_a AS driver_id, @driver_b AS other_id
        UNION ALL SELECT @driver_b, @driver_a
    ) pair
    WHERE NOT EXISTS (
        SELECT 1 FROM result r WHERE r.race_id = weekend.id AND r.driver_id = pair.driver_id
        AND (r.position_id IS NOT NULL OR r.pole <> 0 OR r.fastlap <> 0)
    ) AND NOT EXISTS (
        SELECT 1 FROM sprint sp WHERE sp.race_id = weekend.id AND sp.driver_id = pair.driver_id
        AND sp.position_id IS NOT NULL
    ) AND (
        EXISTS (
            SELECT 1 FROM result r WHERE r.race_id = weekend.id AND r.driver_id = pair.other_id
            AND (r.position_id IS NOT NULL OR r.pole <> 0 OR r.fastlap <> 0)
        ) OR EXISTS (
            SELECT 1 FROM sprint sp WHERE sp.race_id = weekend.id AND sp.driver_id = pair.other_id
            AND sp.position_id IS NOT NULL
        )
    );

    INSERT INTO v004_result_backup
    SELECT r.* FROM result r
    JOIN v004_non_participants target ON target.race_id = r.race_id AND target.driver_id = r.driver_id
    WHERE r.position_id IS NULL AND r.pole = 0 AND r.fastlap = 0
    AND NOT EXISTS (SELECT 1 FROM v004_result_backup b WHERE b.id = r.id);

    INSERT INTO v004_sprint_backup
    SELECT sp.* FROM sprint sp
    JOIN v004_non_participants target ON target.race_id = sp.race_id AND target.driver_id = sp.driver_id
    WHERE sp.position_id IS NULL
    AND NOT EXISTS (SELECT 1 FROM v004_sprint_backup b WHERE b.id = sp.id);

    -- Lista exacta respaldada para este intento, antes de borrar. La app sigue parada.
    SELECT b.* FROM v004_result_backup b
    JOIN result r ON r.id = b.id AND r.race_id = b.race_id AND r.driver_id = b.driver_id
        AND r.position_id IS NULL AND r.pole = b.pole AND r.fastlap = b.fastlap
    JOIN v004_non_participants target ON target.race_id = b.race_id AND target.driver_id = b.driver_id
    WHERE b.position_id IS NULL AND b.pole = 0 AND b.fastlap = 0 ORDER BY b.id;

    SELECT b.* FROM v004_sprint_backup b
    JOIN sprint sp ON sp.id = b.id AND sp.race_id = b.race_id AND sp.driver_id = b.driver_id
        AND sp.position_id IS NULL
    JOIN v004_non_participants target ON target.race_id = b.race_id AND target.driver_id = b.driver_id
    WHERE b.position_id IS NULL ORDER BY b.id;

    DELETE r FROM result r
    JOIN v004_result_backup b ON b.id = r.id AND b.race_id = r.race_id AND b.driver_id = r.driver_id
    JOIN v004_non_participants target ON target.race_id = b.race_id AND target.driver_id = b.driver_id
    WHERE r.position_id IS NULL AND r.pole = 0 AND r.fastlap = 0
      AND b.position_id IS NULL AND b.pole = 0 AND b.fastlap = 0;

    DELETE sp FROM sprint sp
    JOIN v004_sprint_backup b ON b.id = sp.id AND b.race_id = sp.race_id AND b.driver_id = sp.driver_id
    JOIN v004_non_participants target ON target.race_id = b.race_id AND target.driver_id = b.driver_id
    WHERE sp.position_id IS NULL AND b.position_id IS NULL;

    DROP TEMPORARY TABLE v004_non_participants;
    COMMIT;
END//
DELIMITER ;
