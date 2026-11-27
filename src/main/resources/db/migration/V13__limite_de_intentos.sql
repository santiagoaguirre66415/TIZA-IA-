-- Contadores del limitador de intentos, compartidos entre todas las instancias de la aplicacion.
CREATE TABLE rate_limits (
    bucket       VARCHAR(255) NOT NULL,
    window_start BIGINT       NOT NULL,
    hits         INT          NOT NULL,
    PRIMARY KEY (bucket, window_start)
);
CREATE INDEX idx_rate_limits_window ON rate_limits (window_start);
