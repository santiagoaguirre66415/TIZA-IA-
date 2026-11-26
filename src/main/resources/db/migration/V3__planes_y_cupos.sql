-- Planes editables y cupo mensual de consultas. Los codigos conservan los textos que ya guardaban
-- users.plan y payments.plan, asi que no se migran datos de usuarios ni de pagos.
-- Bases creadas por el prototipo (Hibernate 6 sobre PostgreSQL) traen un CHECK que limita plan a los 3 codigos
-- originales; con planes en tabla ese CHECK sobra y bloquearia codigos nuevos.
ALTER TABLE users DROP CONSTRAINT IF EXISTS users_plan_check;
ALTER TABLE payments DROP CONSTRAINT IF EXISTS payments_plan_check;

CREATE TABLE plans (
    code VARCHAR(20) PRIMARY KEY,
    label VARCHAR(60) NOT NULL,
    price_cop BIGINT NOT NULL,
    rag BOOLEAN NOT NULL,
    monthly_quota INT NOT NULL,
    active BOOLEAN NOT NULL,
    sort_order INT NOT NULL
);

INSERT INTO plans (code, label, price_cop, rag, monthly_quota, active, sort_order) VALUES ('NINGUNO', 'Sin plan', 0, FALSE, 0, FALSE, 0);
INSERT INTO plans (code, label, price_cop, rag, monthly_quota, active, sort_order) VALUES ('BASICO', 'Plan Básico', 20000, FALSE, 100, TRUE, 1);
INSERT INTO plans (code, label, price_cop, rag, monthly_quota, active, sort_order) VALUES ('AVANZADO', 'Plan Avanzado (RAG)', 100000, TRUE, 400, TRUE, 2);

ALTER TABLE users ADD COLUMN period_used INT DEFAULT 0 NOT NULL;
ALTER TABLE users ADD COLUMN plan_started_at TIMESTAMP WITH TIME ZONE;

ALTER TABLE users ADD CONSTRAINT fk_users_plan FOREIGN KEY (plan) REFERENCES plans (code);
ALTER TABLE payments ADD CONSTRAINT fk_payments_plan FOREIGN KEY (plan) REFERENCES plans (code);
