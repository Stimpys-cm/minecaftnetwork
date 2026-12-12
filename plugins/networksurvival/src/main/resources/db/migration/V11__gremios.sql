-- T5.2: gremios de oficio. Encargo semanal por gremio, aporte de cada jugador y elección mensual del evento extra.
CREATE TABLE guild_weeks (
  week          CHAR(8)     NOT NULL,
  guild         VARCHAR(16) NOT NULL,
  total         BIGINT      NOT NULL DEFAULT 0,
  target        BIGINT      NOT NULL,
  completed_at  DATETIME(3) NULL,
  PRIMARY KEY (week, guild)
) ENGINE=InnoDB;

CREATE TABLE guild_contrib (
  week      CHAR(8)     NOT NULL,
  guild     VARCHAR(16) NOT NULL,
  uuid      BINARY(16)  NOT NULL,
  amount    BIGINT      NOT NULL DEFAULT 0,
  rewarded  TINYINT(1)  NOT NULL DEFAULT 0,
  PRIMARY KEY (week, guild, uuid),
  KEY idx_gc_uuid (uuid, rewarded)
) ENGINE=InnoDB;

CREATE TABLE guild_month (
  month    CHAR(7)     NOT NULL,          -- '2026-12': mes que ganó; elige el evento extra
  guild    VARCHAR(16) NOT NULL,
  chooser  BINARY(16)  NULL,              -- quien más aportó en ese gremio ese mes
  event    VARCHAR(32) NULL,
  PRIMARY KEY (month)
) ENGINE=InnoDB;
