-- =============================================================================
-- V009: restaurar la carrera original de los precios respaldados (MariaDB 10.6)
-- Ejecutar con todas las escrituras paradas y los mismos ids que en V009.
-- No usar --force. Conserva el respaldo y solo cambia race_id; requiere el mismo
-- esquema de columnas. Una fila ausente, alterada o en otra carrera aborta todo.
-- Repetir admite las filas ya restauradas si siguen coincidiendo en equipo y precio.
-- Un conflicto de la clave (race_id, team_id) revierte toda la restauración.
-- La restauración y la retirada de la marca V009 se confirman juntas.
-- =============================================================================
SET @wrong_race = 3;
SET @right_race = 51;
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
        SELECT 1 FROM v009_fantasy_price_team_backup b
        LEFT JOIN fantasy_price_team p ON p.id = b.id
        WHERE p.id IS NULL OR NOT (b.race_id <=> @wrong_race)
           OR NOT (p.team_id <=> b.team_id) OR NOT (p.price <=> b.price)
           OR (NOT (p.race_id <=> @right_race) AND NOT (p.race_id <=> b.race_id))
    ) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'V009 rollback: una fila respaldada falta o tiene datos diferentes';
    END IF;

    UPDATE fantasy_price_team p
    JOIN v009_fantasy_price_team_backup b ON b.id = p.id
        AND b.team_id = p.team_id AND b.price = p.price
    SET p.race_id = b.race_id
    WHERE p.race_id = @right_race;

    DELETE FROM schema_migration WHERE version = 'V009';
    COMMIT;
END//
DELIMITER ;
