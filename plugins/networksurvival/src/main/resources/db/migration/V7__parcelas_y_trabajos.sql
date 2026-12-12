-- T3.4: impuestos de parcelas y trabajos periódicos (cobro diario, mantenimiento semanal) que corren una sola vez.

-- Un trabajo por nombre: last_run es el número de periodo (día o semana) en que corrió por última vez.
CREATE TABLE server_jobs (
  name      VARCHAR(32) NOT NULL,
  last_run  BIGINT      NOT NULL DEFAULT 0,
  PRIMARY KEY (name)
) ENGINE=InnoDB;

-- Impuesto diario base de la ciudad (centavos); cada parcela lo multiplica por su tipo.
ALTER TABLE cities ADD COLUMN daily_tax BIGINT NOT NULL DEFAULT 0;

-- Desde cuándo debe impuestos (para la gracia → congelada → desalojo).
ALTER TABLE plots ADD COLUMN tax_debt_since DATETIME(3) NULL;
