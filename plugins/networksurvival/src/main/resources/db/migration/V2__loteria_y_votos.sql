-- V2 (T1.5): lotería del domingo y registro de votos. Migración inmutable.

-- Boletos de la semana (week_start = lunes de esa semana).
CREATE TABLE lottery_tickets (
  week_start DATE       NOT NULL,
  uuid       BINARY(16) NOT NULL,
  tickets    SMALLINT UNSIGNED NOT NULL DEFAULT 0,
  PRIMARY KEY (week_start, uuid)
) ENGINE=InnoDB;

-- Un sorteo por semana: quién ganó y cuánto (centavos).
CREATE TABLE lottery_draws (
  week_start DATE        NOT NULL,
  winner     BINARY(16)  NULL,
  pot        BIGINT      NOT NULL,
  prize      BIGINT      NOT NULL,
  drawn_at   DATETIME(3) NOT NULL,
  PRIMARY KEY (week_start)
) ENGINE=InnoDB;

-- Un voto premiado por sitio, por conexión (hash de IP) y por día.
CREATE TABLE vote_log (
  day      DATE        NOT NULL,
  site     VARCHAR(32) NOT NULL,
  ip_hash  BINARY(32)  NOT NULL,
  uuid     BINARY(16)  NOT NULL,
  voted_at DATETIME(3) NOT NULL,
  PRIMARY KEY (day, site, ip_hash),
  KEY idx_vote_uuid (uuid, day)
) ENGINE=InnoDB;
