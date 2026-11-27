-- Asistentes de IA seleccionables en el chat: cada uno con sus instrucciones, su modelo (opcional) y si exige el Plan Avanzado.
CREATE TABLE assistants (
    code          VARCHAR(30)  PRIMARY KEY,
    name          VARCHAR(80)  NOT NULL,
    description   VARCHAR(240) NOT NULL,
    instructions  TEXT         NOT NULL,
    model         VARCHAR(80),
    requires_rag  BOOLEAN      NOT NULL DEFAULT FALSE,
    quota_weight  INT          NOT NULL DEFAULT 1,
    active        BOOLEAN      NOT NULL DEFAULT TRUE,
    sort_order    INT          NOT NULL DEFAULT 0
);
ALTER TABLE conversations ADD COLUMN assistant VARCHAR(30);