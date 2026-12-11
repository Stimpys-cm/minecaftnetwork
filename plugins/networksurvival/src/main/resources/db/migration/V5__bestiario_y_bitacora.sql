-- T2.7: Bestiario (muertes por mob), Bitácora del Explorador (páginas encontradas) y títulos.
CREATE TABLE bestiary (
  uuid   BINARY(16) NOT NULL,
  mob    VARCHAR(48) NOT NULL,              -- clave del tipo de entidad (zombie, cave_spider…)
  kills  INT UNSIGNED NOT NULL DEFAULT 0,
  PRIMARY KEY (uuid, mob)
) ENGINE=InnoDB;

CREATE TABLE journal_pages (
  uuid      BINARY(16) NOT NULL,
  page_id   VARCHAR(48) NOT NULL,
  found_at  DATETIME(3) NOT NULL,
  PRIMARY KEY (uuid, page_id)
) ENGINE=InnoDB;

CREATE TABLE player_titles (
  uuid       BINARY(16) NOT NULL,
  title_id   VARCHAR(48) NOT NULL,
  earned_at  DATETIME(3) NOT NULL,
  PRIMARY KEY (uuid, title_id)
) ENGINE=InnoDB;
