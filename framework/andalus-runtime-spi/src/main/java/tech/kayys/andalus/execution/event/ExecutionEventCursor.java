package tech.kayys.andalus.execution.event;

import java.nio.ByteBuffer;
import java.util.Base64;

/**
 * Versioned opaque cursor encoding for event-ledger append positions.
 *
 * <p>The cursor is only a position, never an authorization token. Every page
 * query must still be scoped by the authenticated tenant and execution IDs.</p>
 */
public final class ExecutionEventCursor {

    private static final String PREFIX = "v1.";
    private static final int ENCODED_BYTES = Long.BYTES;

    private ExecutionEventCursor() {
    }

    public static String encode(long position) {
        if (position < 0) {
            throw new IllegalArgumentException("cursor position cannot be negative");
        }
        byte[] bytes = ByteBuffer.allocate(ENCODED_BYTES).putLong(position).array();
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static long decode(String cursor) {
        if (cursor == null || !cursor.startsWith(PREFIX)) {
            throw new IllegalArgumentException("Invalid or unsupported execution-history cursor");
        }
        try {
            byte[] bytes = Base64.getUrlDecoder().decode(cursor.substring(PREFIX.length()));
            if (bytes.length != ENCODED_BYTES) {
                throw new IllegalArgumentException("Invalid execution-history cursor length");
            }
            long position = ByteBuffer.wrap(bytes).getLong();
            if (position < 0) {
                throw new IllegalArgumentException("Invalid execution-history cursor position");
            }
            return position;
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("Invalid execution-history cursor", invalid);
        }
    }
}
