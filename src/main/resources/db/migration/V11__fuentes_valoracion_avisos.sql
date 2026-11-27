-- Fuentes de cada respuesta (titulos de la normativa usada), valoracion del usuario y control de avisos de vencimiento.
ALTER TABLE messages ADD COLUMN sources TEXT;
ALTER TABLE messages ADD COLUMN feedback SMALLINT;
ALTER TABLE users ADD COLUMN expiry_notice_for TIMESTAMP WITH TIME ZONE;