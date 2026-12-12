-- T5.1: Proyectos de la Aldea. Lo donado se destruye (sumidero); aquí queda el avance, los donantes y el registro.
CREATE TABLE village_projects (
  id            VARCHAR(32) NOT NULL,
  phase         TINYINT UNSIGNED NOT NULL DEFAULT 0,
  completed_at  DATETIME(3) NULL,
  PRIMARY KEY (id)
) ENGINE=InnoDB;

CREATE TABLE village_project_progress (
  project  VARCHAR(32) NOT NULL,
  item     VARCHAR(48) NOT NULL,          -- item:OAK_LOG, esencia:bosque o dinero (centavos)
  amount   BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY (project, item)
) ENGINE=InnoDB;

CREATE TABLE village_project_donors (
  project     VARCHAR(32) NOT NULL,
  uuid        BINARY(16) NOT NULL,
  points      BIGINT NOT NULL DEFAULT 0,
  first_at    DATETIME(3) NOT NULL,
  PRIMARY KEY (project, uuid),
  KEY idx_vpd_points (project, points)
) ENGINE=InnoDB;

CREATE TABLE village_project_log (
  id       BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  project  VARCHAR(32) NOT NULL,
  uuid     BINARY(16) NOT NULL,
  item     VARCHAR(48) NOT NULL,
  amount   BIGINT NOT NULL,
  ts       DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  KEY idx_vpl_uuid (uuid, ts)
) ENGINE=InnoDB;
