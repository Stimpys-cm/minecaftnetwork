-- T3.7: Tablón de Contratos P2P (con dinero en garantía), reputación (/gracias) y mentoría.
CREATE TABLE p2p_contracts (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  poster      BINARY(16)  NOT NULL,
  material    VARCHAR(48) NOT NULL,
  amount      INT UNSIGNED NOT NULL,
  reward      BIGINT NOT NULL,                  -- centavos en garantía (ya descontados al que publica)
  fee         BIGINT NOT NULL DEFAULT 0,        -- comisión que se destruye al cumplirse
  status      ENUM('OPEN','DONE','CANCELLED','EXPIRED') NOT NULL DEFAULT 'OPEN',
  filler      BINARY(16)  NULL,
  created_at  DATETIME(3) NOT NULL,
  expires_at  DATETIME(3) NOT NULL,
  closed_at   DATETIME(3) NULL,
  PRIMARY KEY (id),
  KEY idx_p2p_open (status, expires_at),
  KEY idx_p2p_poster (poster, status)
) ENGINE=InnoDB;

CREATE TABLE reputation_thanks (
  giver   BINARY(16) NOT NULL,
  target  BINARY(16) NOT NULL,
  day     DATE NOT NULL,
  given_at DATETIME(3) NOT NULL,
  PRIMARY KEY (giver, target, day),
  KEY idx_thanks_target (target)
) ENGINE=InnoDB;

CREATE TABLE mentorships (
  mentee      BINARY(16) NOT NULL,
  mentor      BINARY(16) NOT NULL,
  started_at  DATETIME(3) NOT NULL,
  tool_at     DATETIME(3) NULL,     -- hito: primera herramienta nivel II
  dungeon_at  DATETIME(3) NULL,     -- hito: primera mazmorra ganada
  city_at     DATETIME(3) NULL,     -- hito: ciudadanía
  PRIMARY KEY (mentee),
  KEY idx_mentor (mentor)
) ENGINE=InnoDB;
