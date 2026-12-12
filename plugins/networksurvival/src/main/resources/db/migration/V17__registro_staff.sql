-- Modo staff: registro de lo que hace el staff en el Survival (entrar y salir del modo, ver inventarios, congelar,
-- teletransportarse a un jugador). Solo se agregan filas; nadie las edita ni las borra desde el juego.
CREATE TABLE staff_actions (
  id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  staff        BINARY(16)   NOT NULL,
  staff_name   VARCHAR(16)  NOT NULL,
  action       VARCHAR(24)  NOT NULL,
  target       BINARY(16)   NULL,
  target_name  VARCHAR(16)  NULL,
  detail       VARCHAR(200) NOT NULL DEFAULT '',
  created_at   DATETIME(3)  NOT NULL,
  PRIMARY KEY (id),
  KEY idx_staff_actions_time (created_at),
  KEY idx_staff_actions_target (target_name, created_at),
  KEY idx_staff_actions_staff (staff_name, created_at)
) ENGINE=InnoDB;
