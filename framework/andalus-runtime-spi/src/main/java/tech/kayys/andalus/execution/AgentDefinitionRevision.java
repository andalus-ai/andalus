package tech.kayys.andalus.execution;

import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Portable identity of an immutable definition revision owned by an integrating host.
 *
 * <p>The Runtime stores this coordinate as evidence; the host remains responsible
 * for exact historical lookup, content verification, mapping and authorization.</p>
 */
public record AgentDefinitionRevision(
        String hostNamespace,
        String tenantId,
        String definitionKind,
        String definitionId,
        int publishedVersion,
        String documentSha256,
        int mapperCompatibilityVersion) {

    private static final Pattern SHA_256 = Pattern.compile("[a-f0-9]{64}");

    public AgentDefinitionRevision {
        requireText(hostNamespace, "hostNamespace");
        requireText(tenantId, "tenantId");
        requireText(definitionKind, "definitionKind");
        requireText(definitionId, "definitionId");
        if (publishedVersion < 1) {
            throw new IllegalArgumentException("publishedVersion must be >= 1");
        }
        if (documentSha256 == null || !SHA_256.matcher(documentSha256).matches()) {
            throw new IllegalArgumentException("documentSha256 must be lowercase SHA-256 hex");
        }
        if (mapperCompatibilityVersion < 1) {
            throw new IllegalArgumentException("mapperCompatibilityVersion must be >= 1");
        }
    }

    /** Stable, allow-listed checkpoint representation; contains no host objects or credentials. */
    public Map<String, Object> toMetadataValue() {
        return Map.of(
                "hostNamespace", hostNamespace,
                "tenantId", tenantId,
                "definitionKind", definitionKind,
                "definitionId", definitionId,
                "publishedVersion", publishedVersion,
                "documentSha256", documentSha256,
                "mapperCompatibilityVersion", mapperCompatibilityVersion);
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
    }
}
