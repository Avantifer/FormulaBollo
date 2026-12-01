-- Fixture sintética: nombres inventados. El id de temporada NO es su número.
INSERT INTO season (id, number, name, year) VALUES (30, 3, 'Pruebas tres', '2026'), (3, 2, 'Pruebas dos', '2025');
INSERT INTO team (id, name, logo_image, car_image, season_id) VALUES
    (1, 'Equipo Nube', '', '', 30), (2, 'Equipo Brisa', '', '', 30);
INSERT INTO driver (id, name, number, team_id, season_id) VALUES
    (45, 'Piloto Nube', 1, 1, 30), (62, 'Piloto Nube', 2, 2, 30),
    (77, 'Piloto Brisa', 3, 1, 30), (80, 'Piloto Nube', 4, NULL, 3);
INSERT INTO `position` (id, position_number, points) VALUES (1, 1, 25);
INSERT INTO sprint_position (id, position_number, points) VALUES (1, 1, 8);
INSERT INTO race (id, name, date_start, flag_image, circuit_image, finished, season_id) VALUES
    (1, 'Prueba 1', '2026-01-01', '', '', 1, 30),
    (2, 'Prueba 2', '2026-01-02', '', '', 1, 30),
    (3, 'Prueba 3', '2026-01-03', '', '', 1, 30),
    (4, 'Prueba 4', '2026-01-04', '', '', 1, 30),
    (5, 'Prueba 5', '2026-01-05', '', '', 1, 30),
    (6, 'Prueba 6', '2026-01-06', '', '', 1, 30),
    (7, 'Prueba 7', '2026-01-07', '', '', 1, 30),
    (8, 'Prueba 8', '2026-01-08', '', '', 1, 30),
    (9, 'Prueba 9', '2026-01-09', '', '', 1, 30),
    (10, 'Prueba 10', '2026-01-10', '', '', 1, 30),
    (20, 'Otra temporada', '2025-01-01', '', '', 1, 3);
INSERT INTO result (id, race_id, driver_id, position_id, pole, fastlap) VALUES
    (11, 1, 45, 1, 0, 0), (12, 1, 62, NULL, 0, 0), (13, 1, 77, NULL, 0, 0),
    (21, 2, 45, NULL, 0, 0), (22, 2, 62, 1, 0, 0),
    (31, 3, 45, NULL, 0, 0), (32, 3, 62, NULL, 0, 0),
    (41, 4, 45, NULL, 0, 0), (42, 4, 62, NULL, 0, 0),
    (51, 5, 45, NULL, 1, 0), (52, 5, 62, NULL, 0, 0),
    (61, 6, 45, NULL, 0, 0), (62, 6, 62, NULL, 0, 1),
    (71, 7, 45, 1, 0, 0), (72, 7, 62, 1, 0, 0),
    (81, 8, 45, NULL, 0, 0), (82, 8, 62, NULL, 0, 0),
    (91, 9, 45, NULL, 0, 0),
    (101, 10, 45, NULL, 0, 1), (102, 10, 62, NULL, 1, 0),
    (201, 20, 45, 1, 0, 0), (202, 20, 62, NULL, 0, 0);
INSERT INTO sprint (id, race_id, driver_id, position_id) VALUES
    (111, 1, 45, NULL), (112, 1, 62, NULL),
    (121, 2, 45, NULL), (122, 2, 62, NULL),
    (131, 3, 45, NULL), (132, 3, 62, 1),
    (141, 4, 45, NULL), (142, 4, 62, NULL),
    (181, 8, 45, 1), (182, 8, 62, NULL);
INSERT INTO penalty (id, race_id, driver_id, reason) VALUES (1, 1, 62, 'Prueba sintética');
INSERT INTO fantasy_points_driver (id, race_id, driver_id, points) VALUES (1, 1, 62, 7);
INSERT INTO fantasy_price_driver (id, race_id, driver_id, price) VALUES (1, 1, 62, 1234567);
