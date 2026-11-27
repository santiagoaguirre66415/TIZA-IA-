-- El nombre del plan no debe mostrar jerga tecnica (RAG). Solo se cambia si nadie lo habia editado.
UPDATE plans SET label = 'Plan Avanzado' WHERE code = 'AVANZADO' AND label = 'Plan Avanzado (RAG)';
