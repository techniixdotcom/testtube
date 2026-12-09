package org.schabi.newpipe.extractor.services.youtube.extractors;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;

import javax.annotation.Nullable;

final class YoutubeCommentActions {
    private static final int MAX_DEPTH = 24;

    private YoutubeCommentActions() {
    }

    @Nullable
    static String action(@Nullable final JsonObject root, final String button) {
        final JsonObject command = findObject(root, button, 0);
        final JsonObject endpoint = findObject(command, "performCommentActionEndpoint", 0);
        return endpoint == null ? null : nonEmpty(endpoint.getString("action"));
    }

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
        return find(node, key, JsonObject.class, depth);
    }

    @Nullable
    private static String findString(@Nullable final Object node, final String key,
                                     final int depth) {
        return find(node, key, String.class, depth);
    }

    @Nullable
    private static <T> T find(@Nullable final Object node, final String key,
                              final Class<T> type, final int depth) {
        if (node == null || depth > MAX_DEPTH) {
            return null;
        }
        final Iterable<?> children;
        if (node instanceof JsonObject) {
            final JsonObject object = (JsonObject) node;
            final Object direct = object.get(key);
            if (type.isInstance(direct)) {
                return type.cast(direct);
            }
            children = object.values();
        } else if (node instanceof JsonArray) {
            children = (JsonArray) node;
        } else {
            return null;
        }
        for (final Object value : children) {
            final T found = find(value, key, type, depth + 1);
            if (found != null) {
                return found;
            }
        }
        return null;
    }
}
