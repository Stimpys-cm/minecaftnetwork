-- T6.2/T6.3: Puntos de Gratitud (se ganan cuando agradecen tu booster; se canjean por títulos, nunca por dinero)
-- y compras de la tienda propia (Stripe y Clip): un pago que caduca sin pagarse queda EXPIRADO.
CREATE TABLE gratitude_points (
  uuid    BINARY(16)   NOT NULL,
  points  INT UNSIGNED NOT NULL DEFAULT 0,
  earned  INT UNSIGNED NOT NULL DEFAULT 0,
  PRIMARY KEY (uuid)
) ENGINE=InnoDB;

ALTER TABLE store_purchases
  MODIFY status ENUM('PENDIENTE','ENTREGADO','REEMBOLSADO','CONTRACARGO','EXPIRADO') NOT NULL;
