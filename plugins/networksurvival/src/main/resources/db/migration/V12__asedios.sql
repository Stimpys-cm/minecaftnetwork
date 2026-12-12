-- T5.5: Guerras de Asedio (arena aparte; ningún bloque del mundo cambia).
CREATE TABLE siege_wars (
  id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  attacker     INT UNSIGNED NOT NULL,          -- nations.id
  defender     INT UNSIGNED NOT NULL,
  declared_at  DATETIME(3) NOT NULL,
  starts_at    DATETIME(3) NOT NULL,
  state        ENUM('PROGRAMADA','EN_CURSO','TERMINADA') NOT NULL DEFAULT 'PROGRAMADA',
  winner       INT UNSIGNED NULL,
  bonus_until  DATETIME(3) NULL,               -- +% esencias en el mundo de recursos para la nación ganadora
  PRIMARY KEY (id),
  KEY idx_siege_state (state, starts_at),
  KEY idx_siege_bonus (bonus_until)
) ENGINE=InnoDB;
