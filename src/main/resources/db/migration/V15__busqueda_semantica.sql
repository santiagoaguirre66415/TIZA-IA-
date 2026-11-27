-- Vector de significado de cada fragmento de normativa (busqueda semantica opcional). Texto base64 de floats.
ALTER TABLE knowledge_entries ADD COLUMN embedding TEXT;
ALTER TABLE knowledge_entries ADD COLUMN embedding_model VARCHAR(100);
