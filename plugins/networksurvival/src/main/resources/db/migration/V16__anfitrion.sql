-- Kit de Anfitrión: eventos que organizan los jugadores con buena reputación. El premio queda en garantía (se retiró de
-- la cartera del anfitrión con su movimiento en el ledger) hasta que se entrega, se cancela o vence.
CREATE TABLE host_events (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  host        BINARY(16)   NOT NULL,
  name        VARCHAR(64)  NOT NULL,
  prize       BIGINT       NOT NULL,
  world       VARCHAR(64)  NOT NULL,
  x           INT          NOT NULL,
  y           INT          NOT NULL,
  z           INT          NOT NULL,
  radius      INT          NOT NULL,
  state       ENUM('ABIERTO','PREMIADO','CANCELADO','VENCIDO') NOT NULL DEFAULT 'ABIERTO',
  winner      BINARY(16)   NULL,
  created_at  DATETIME(3)  NOT NULL,
  ends_at     DATETIME(3)  NOT NULL,
  closed_at   DATETIME(3)  NULL,
  PRIMARY KEY (id),
  KEY idx_host_events_state (state),
  KEY idx_host_events_host (host, created_at)
) ENGINE=InnoDB;
