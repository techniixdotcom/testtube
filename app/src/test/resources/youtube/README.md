Saved YouTube responses for the parser tests in `extractor/youtube`.

These are written in the shape YouTube's responses had when the parsers were made, trimmed to
the parts the parsers read. When YouTube changes a response and something breaks in the app,
save the real response here (same file name, or a new one with a new test), run the tests, and
fix the parser until they pass again.

| File | Request it answers |
| --- | --- |
| `comment_action_ok.json`, `comment_action_failed.json` | comment/perform_comment_action (like, unlike) |
| `comment_refused.json` | any request YouTube refuses (signed out, bad parameters) |
| `comment_created_entity.json` | comment/create_comment, newer answer with a comment entity |
| `reply_created_renderer.json` | comment/create_comment_reply, older answer with a commentRenderer |
| `comment_unconfirmed.json` | a post YouTube neither confirmed nor refused |
| `watch_next.json`, `watch_next_minimal.json`, `watch_removed.json` | next (the watch page) |
| `watch_autoplay_set.json`, `watch_autoplay_overlay.json` | next, the video YouTube autoplays |
| `tv_next.json`, `tv_next_pivot.json`, `tv_next_empty.json` | next as the TV app (TVHTML5), signed out |
| `tv_next_more.json`, `tv_next_more_end.json` | next as the TV app with a shelf continuation |
| `oembed.json`, `oembed_no_author.json` | youtube.com/oembed |
| `continuation_direct.json`, `continuation_command.json` | browse / search continuationItemRenderer |
| `channel_feed.xml` | youtube.com/feeds/videos.xml?channel_id=… |
