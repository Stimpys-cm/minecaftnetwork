-- T2.3: árbol de talentos. Una elección (A o B) por habilidad cada 5 niveles.
CREATE TABLE talents (
  uuid        BINARY(16) NOT NULL,
  skill       ENUM('MINERIA','EXCAVACION','TALA','AGRICULTURA','PESCA','COMBATE') NOT NULL,
  tier        TINYINT UNSIGNED NOT NULL,          -- nivel del escalón: 5, 10, ..., 50
  choice      CHAR(1) NOT NULL,                   -- 'A' o 'B'
  chosen_at   DATETIME(3) NOT NULL,
  PRIMARY KEY (uuid, skill, tier)
) ENGINE=InnoDB;

-- Reinicio gratis: uno por temporada.
CREATE TABLE talent_resets (
  uuid        BINARY(16) NOT NULL,
  season      VARCHAR(32) NOT NULL,
  reset_at    DATETIME(3) NOT NULL,
  paid        BIGINT NOT NULL DEFAULT 0,          -- centavos (0 = el gratis de la temporada)
  PRIMARY KEY (uuid, season, reset_at)
) ENGINE=InnoDB;
