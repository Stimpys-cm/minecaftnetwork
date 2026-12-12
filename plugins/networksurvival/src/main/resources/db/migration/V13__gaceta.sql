-- T5.7: Gaceta Botánica semanal (páginas del libro ya armadas, separadas por \f).
CREATE TABLE gazette (
  week          CHAR(8)     NOT NULL,
  pages         MEDIUMTEXT  NOT NULL,
  published_at  DATETIME(3) NOT NULL,
  PRIMARY KEY (week)
) ENGINE=InnoDB;
