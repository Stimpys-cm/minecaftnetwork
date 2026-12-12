-- T3.6: minutos activos por semana de cada jugador (para el prestigio) y ficha pública de cada ciudad (/ciudades).

CREATE TABLE city_activity (
  uuid     BINARY(16) NOT NULL,
  week     BIGINT     NOT NULL,          -- día (epoch) del último cobro semanal: identifica la semana
  minutes  INT UNSIGNED NOT NULL DEFAULT 0,
  PRIMARY KEY (uuid, week),
  KEY idx_city_activity_week (week)
) ENGINE=InnoDB;

CREATE TABLE city_profile (
  city_id         INT UNSIGNED NOT NULL,
  description     VARCHAR(120) NULL,
  style           VARCHAR(24)  NULL,
  language        VARCHAR(16)  NULL,
  accepts_newbies TINYINT(1)   NOT NULL DEFAULT 1,
  PRIMARY KEY (city_id)
) ENGINE=InnoDB;
