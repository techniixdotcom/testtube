package com.testtube.app.extractor.youtube;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

public final class NotificationResponses {
	private static final int MAX_DEPTH = 16;
	private static final int MAX_ITEMS = 100;
	private static final String SECTION = "multiPageMenuNotificationSectionRenderer";
	private static final String NOTIFICATION = "notificationRenderer";

	private NotificationResponses() {
	}

	public record Item(@NonNull String id, @Nullable String title, @NonNull String text, @Nullable String time,
	                   @Nullable String avatarUrl, @Nullable String thumbnailUrl, @Nullable String icon,
	                   @Nullable String videoId, @Nullable String link, boolean read, @Nullable String heading) {
	}

	public static int unseenCount(@NonNull JsonObject response) {
		return (int) Math.min(YtJson.number(response, "unseenCount"), Integer.MAX_VALUE);
	}

	@NonNull
	public static List<Item> inbox(@NonNull JsonObject response) {
		List<Item> out = new ArrayList<>();
		collect(response, null, out, 0);
		return out;
	}

	@NonNull
	public static List<Item> merge(@NonNull List<Item> newest, @NonNull List<Item> older) {
		Set<String> ids = new HashSet<>();
		for (Item item : newest) ids.add(item.id());
		List<Item> out = new ArrayList<>(newest);
		for (Item item : older) {
			if (ids.add(item.id())) out.add(item);
		}
		return out;
	}

	private static void collect(@Nullable Object node, @Nullable String heading, @NonNull List<Item> out, int depth) {
		if (depth > MAX_DEPTH || out.size() >= MAX_ITEMS) return;
		if (node instanceof JsonArray array) {
			String pending = heading;
			for (Object child : array) {
				int before = out.size();
				collect(child, pending, out, depth + 1);
				if (out.size() > before) pending = null;
			}
			return;
		}
		if (!(node instanceof JsonObject object)) return;
		if (object.get(NOTIFICATION) instanceof JsonObject renderer) {
			Item item = item(renderer, heading);
			if (item != null) out.add(item);
			return;
		}
		if (object.get(SECTION) instanceof JsonObject section) {
			collect(section.getArray("items"), heading(section), out, depth + 1);
			return;
		}
		for (String key : new TreeSet<>(object.keySet())) collect(object.get(key), null, out, depth + 1);
	}

	@Nullable
	private static String heading(@NonNull JsonObject section) {
		for (String key : new TreeSet<>(section.keySet())) {
			if (!(section.get(key) instanceof JsonObject holder)) continue;
			JsonObject title = YtJson.find(holder, "title");
			String text = clean(YtJson.text(title != null ? title : holder));
			if (text != null) return text;
		}
		return null;
	}

	@Nullable
	private static Item item(@NonNull JsonObject renderer, @Nullable String heading) {
		String title = clean(YtJson.text(renderer.getObject("title")));
		String text = clean(YtJson.text(renderer.getObject("shortMessage")));
		if (text == null) {
			text = title;
			title = null;
		}
		if (text == null) return null;
		JsonObject target = renderer.getObject("navigationEndpoint");
		String videoId = YtJson.string(target, "videoId");
		String id = renderer.isString("notificationId") ? renderer.getString("notificationId")
						: renderer.isNumber("notificationId") ? String.valueOf(renderer.getLong("notificationId"))
						: videoId + ":" + text.hashCode();
		return new Item(id, title, text, clean(YtJson.text(renderer.getObject("sentTimeText"))),
						image(renderer.getObject("thumbnail")), image(renderer.getObject("videoThumbnail")),
						renderer.getObject("icon").getString("iconType"), videoId, YtJson.string(target, "url"),
						renderer.getBoolean("read"), heading);
	}

	@Nullable
	private static String image(@NonNull JsonObject holder) {
		String url = YtJson.largestThumbnail(holder);
		return url != null && url.startsWith("//") ? "https:" + url : url;
	}

	@Nullable
	private static String clean(@Nullable String text) {
		if (text == null) return null;
		String out = text.replace("\u00ad", "").trim();
		return out.isEmpty() ? null : out;
	}
}
