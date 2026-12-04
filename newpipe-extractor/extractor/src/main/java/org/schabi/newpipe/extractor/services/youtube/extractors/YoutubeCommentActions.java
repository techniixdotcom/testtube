package org.schabi.newpipe.extractor.services.youtube.extractors;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;

import javax.annotation.Nullable;

/**
 * Finds the signed-in actions (like, unlike, reply) in a comment's JSON. YouTube moves these
 * around between layouts, so they're looked up by key under the button they belong to, not by
 * a fixed path.
 */
final class YoutubeCommentActions {
    private static final int MAX_DEPTH = 24;

    private YoutubeCommentActions() {
    }

    /** {@code performCommentActionEndpoint.action} under {@code button}, if any. */
    @Nullable
    static String action(@Nullable final JsonObject root, final String button) {
        final JsonObject command = findObject(root, button, 0);
        final JsonObject endpoint = findObject(command, "performCommentActionEndpoint", 0);
        return endpoint == null ? null : nonEmpty(endpoint.getString("action"));
    }

    /** {@code createReplyParams} under {@code button}, if any. */
    @Nullable
    static String replyParams(@Nullable final JsonObject root, final String button) {
        return nonEmpty(findString(findObject(root, button, 0), "createReplyParams", 0));
    }

    @Nullable
    private static String nonEmpty(@Nullable final String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    @Nullable
    static JsonObject findObject(@Nullable final Object node, final String key, final int depth) {
        if (node == null || depth > MAX_DEPTH) {
            return null;
        }
        if (node instanceof JsonObject) {
            final JsonObject object = (JsonObject) node;
            final Object direct = object.get(key);
            if (direct instanceof JsonObject) {
                return (JsonObject) direct;
            }
            for (final Object value : object.values()) {
                final JsonObject found = findObject(value, key, depth + 1);
                if (found != null) {
                    return found;
                }
            }
        } else if (node instanceof JsonArray) {
            for (final Object value : (JsonArray) node) {
                final JsonObject found = findObject(value, key, depth + 1);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    @Nullable
    private static String findString(@Nullable final Object node, final String key,
                                     final int depth) {
        if (node == null || depth > MAX_DEPTH) {
            return null;
        }
        if (node instanceof JsonObject) {
            final JsonObject object = (JsonObject) node;
            final Object direct = object.get(key);
            if (direct instanceof String) {
                return (String) direct;
            }
            for (final Object value : object.values()) {
                final String found = findString(value, key, depth + 1);
                if (found != null) {
                    return found;
                }
            }
        } else if (node instanceof JsonArray) {
            for (final Object value : (JsonArray) node) {
                final String found = findString(value, key, depth + 1);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
