-- Se retiro la eleccion de asistente en el chat: se eliminan la tabla y la columna que creo V9.
ALTER TABLE conversations DROP COLUMN assistant;
DROP TABLE assistants;
