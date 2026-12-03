-- =============================================================================
-- V009: trasladar precios de equipos a su temporada correcta (MariaDB 10.6)
-- Parar todas las escrituras y hacer copia de seguridad antes de ejecutar.
-- Editar SOLO estos dos ids. No usar --force. Requiere V003 y V008 aplicadas.
-- Respalda y muestra las filas completas antes de cambiar únicamente race_id.
-- Guarda el respaldo al repetir y tras V009__rollback.sql. Sin candidatas no falla.
-- El traslado y la marca V009 se confirman juntos; repetir conserva ambos.
-- =============================================================================
SET @wrong_race = 3;
SET @right_race = 51;
SET NAMES utf8mb4;

-- Validar las temporadas y los conflictos ANTES de cualquier DDL persistente.
DELIMITER //
BEGIN NOT ATOMIC
    IF NOT EXISTS (
        SELECT 1 FROM race r JOIN season s ON s.id = r.season_id
        WHERE r.id = @wrong_race AND s.number = 1
    ) OR NOT EXISTS (
        SELECT 1 FROM race r JOIN season s ON s.id = r.season_id
        WHERE r.id = @right_race AND s.number = 3
    ) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'V009: carreras existentes de temporadas número 1 y 3 son obligatorias';
    END IF;

    IF EXISTS (
        SELECT 1 FROM fantasy_price_team p
        JOIN team t ON t.id = p.team_id
        JOIN race r ON r.id = @right_race AND r.season_id = t.season_id
        JOIN fantasy_price_team destination ON destination.race_id = @right_race
            AND destination.team_id = p.team_id
        WHERE p.race_id = @wrong_race
    ) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'V009: el destino ya tiene precios para equipos que se deben trasladar';
    END IF;
END//
DELIMITER ;

-- LIKE conserva todas las columnas y claves. Nunca vaciar ni reemplazar el respaldo.
-- El DDL confirma implícitamente; un fallo posterior puede dejar un respaldo vacío.
CREATE TABLE IF NOT EXISTS v009_fantasy_price_team_backup LIKE fantasy_price_team;
CREATE TABLE IF NOT EXISTS schema_migration (
    version VARCHAR(20) NOT NULL PRIMARY KEY,
    applied_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

DELIMITER //
BEGIN NOT ATOMIC
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
        ROLLBACK;
        RESIGNAL;
    END;

    START TRANSACTION;
    -- Un respaldo anterior nunca debe permitir trasladar datos distintos a los guardados.
    IF EXISTS (
        SELECT 1 FROM fantasy_price_team p
        JOIN team t ON t.id = p.team_id
        JOIN race r ON r.id = @right_race AND r.season_id = t.season_id
        JOIN v009_fantasy_price_team_backup b ON b.id = p.id
        WHERE p.race_id = @wrong_race
          AND (NOT (b.race_id <=> p.race_id) OR NOT (b.team_id <=> p.team_id)
               OR NOT (b.price <=> p.price))
    ) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'V009: una fila candidata difiere del respaldo conservado';
    END IF;

    INSERT INTO v009_fantasy_price_team_backup
    SELECT p.* FROM fantasy_price_team p
    JOIN team t ON t.id = p.team_id
    JOIN race r ON r.id = @right_race AND r.season_id = t.season_id
    WHERE p.race_id = @wrong_race
      AND NOT EXISTS (SELECT 1 FROM v009_fantasy_price_team_backup b WHERE b.id = p.id);

    -- Mostrar exactamente las filas respaldadas que se van a trasladar.
    SELECT b.* FROM v009_fantasy_price_team_backup b
    JOIN fantasy_price_team p ON p.id = b.id AND p.race_id = b.race_id
        AND p.team_id = b.team_id AND p.price = b.price
    JOIN team t ON t.id = p.team_id
    JOIN race r ON r.id = @right_race AND r.season_id = t.season_id
    WHERE p.race_id = @wrong_race ORDER BY b.id;

    UPDATE fantasy_price_team p
    JOIN v009_fantasy_price_team_backup b ON b.id = p.id AND b.race_id = p.race_id
        AND b.team_id = p.team_id AND b.price = p.price
    JOIN team t ON t.id = p.team_id
    JOIN race r ON r.id = @right_race AND r.season_id = t.season_id
    SET p.race_id = @right_race
    WHERE p.race_id = @wrong_race;

    INSERT IGNORE INTO schema_migration (version) VALUES ('V009');
    COMMIT;
END//
DELIMITER ;
