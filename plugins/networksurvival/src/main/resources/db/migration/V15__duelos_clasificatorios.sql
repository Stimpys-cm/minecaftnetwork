-- T7.3: duelos clasificatorios del Coliseo. Ranking ELO por temporada y liga (MIXTA para todos, BEDROCK opcional
-- cuando los dos juegan en Bedrock). Los duelos clasificatorios no tienen apuesta.
CREATE TABLE duel_ratings (
  season  VARCHAR(64) NOT NULL,
  league  ENUM('MIXTA','BEDROCK') NOT NULL,
  uuid    BINARY(16)  NOT NULL,
  rating  INT         NOT NULL,
  wins    INT UNSIGNED NOT NULL DEFAULT 0,
  losses  INT UNSIGNED NOT NULL DEFAULT 0,
  PRIMARY KEY (season, league, uuid),
  KEY idx_duel_rating (season, league, rating)
) ENGINE=InnoDB;

ALTER TABLE duels ADD COLUMN ranked TINYINT(1) NOT NULL DEFAULT 0;
