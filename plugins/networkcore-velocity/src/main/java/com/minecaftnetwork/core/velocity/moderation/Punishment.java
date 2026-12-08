package com.minecaftnetwork.core.velocity.moderation;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

/** Una sanción guardada en mcn_punishments. expires null = permanente. */
public record Punishment(long id, Type type, UUID targetUuid, String targetName, String targetIp, boolean ipBased,
                         String reason, String operatorName, String server, long created, Long expires,
                         boolean active, String revokedBy) {

    public enum Type { BAN, MUTE, WARN, KICK }

    public boolean isPermanent() {
        return expires == null;
    }

    /** Activa y sin vencer. */
    public boolean inEffect(long now) {
        return active && (expires == null || expires > now);
    }

    public long remainingSeconds(long now) {
        return expires == null ? -1 : Math.max(0, (expires - now) / 1000);
    }

    static Punishment from(ResultSet rs) throws SQLException {
        long exp = rs.getLong("expires");
        Long expires = rs.wasNull() ? null : exp;
        return new Punishment(
                rs.getLong("id"),
                Type.valueOf(rs.getString("type")),
                UUID.fromString(rs.getString("target_uuid")),
                rs.getString("target_name"),
                rs.getString("target_ip"),
                rs.getBoolean("ip_based"),
                rs.getString("reason"),
                rs.getString("operator_name"),
                rs.getString("server"),
                rs.getLong("created"),
                expires,
                rs.getBoolean("active"),
                rs.getString("revoked_by"));
    }
}
