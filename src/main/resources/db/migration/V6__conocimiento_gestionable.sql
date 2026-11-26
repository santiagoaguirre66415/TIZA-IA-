-- La base de conocimiento (RAG) pasa a ser gestionable desde el panel: fuente, activa/inactiva y fecha.
ALTER TABLE knowledge_entries ADD COLUMN source VARCHAR(200);
ALTER TABLE knowledge_entries ADD COLUMN active BOOLEAN DEFAULT TRUE NOT NULL;
ALTER TABLE knowledge_entries ADD COLUMN created_at TIMESTAMP WITH TIME ZONE;
UPDATE knowledge_entries SET created_at = CURRENT_TIMESTAMP, source = 'Ejemplo orientativo';
ALTER TABLE knowledge_entries ALTER COLUMN created_at SET NOT NULL;
