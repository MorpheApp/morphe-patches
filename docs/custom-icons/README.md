# Custom icon packs

Example packs for the **Custom icons** option of the `Player icon style` and `Shorts icon style` patches,
made from [Tabler Icons](https://github.com/tabler/tabler-icons/tree/0239805680a36bab4e1070529b6744924402d804) (MIT, see the `LICENSE` file in each zip).

| File                                 | Patch option                                    |
|--------------------------------------|-------------------------------------------------|
| `morphe-player-icons-tabler.zip`     | Player icon style, vector drawables             |
| `morphe-player-icons-tabler-png.zip` | Player icon style, the same icons as PNG images |
| `morphe-shorts-icons-tabler.zip`     | Shorts icon style, vector drawables             |
| `morphe-shorts-icons-tabler-png.zip` | Shorts icon style, the same icons as PNG images |

## Using a pack

1. Select a zip in the **Custom icons** option of the patch.
2. Patch and install.
3. Choose **Custom** in the player or Shorts icon style setting of the app.

## Making your own pack

Each icon is a white vector drawable (`.xml`) or a white square PNG image (`.png`, 96x96 pixels is recommended),
named after the icon it replaces. Any icon left out keeps the **Automatic** style.

### Player icon style

| File                                           | Replaces                              |
|------------------------------------------------|---------------------------------------|
| `morphe_add_to_queue_button.xml`               | Add to queue button                   |
| `morphe_fullscreen_enter.xml`                  | Fullscreen button, enter              |
| `morphe_fullscreen_exit.xml`                   | Fullscreen button, exit               |
| `morphe_fullscreen_video_alignment_bottom.xml` | Video alignment button, bottom        |
| `morphe_fullscreen_video_alignment_center.xml` | Video alignment button, center        |
| `morphe_fullscreen_video_alignment_top.xml`    | Video alignment button, top           |
| `morphe_fullscreen_video_scale_fit.xml`        | Video scale button, fit               |
| `morphe_fullscreen_video_scale_stretch.xml`    | Video scale button, stretch           |
| `morphe_fullscreen_video_scale_zoom.xml`       | Video scale button, zoom              |
| `morphe_ic_sc_brightness_auto.xml`             | Swipe controls, auto brightness       |
| `morphe_ic_sc_brightness_full.xml`             | Swipe controls, brightness full       |
| `morphe_ic_sc_brightness_high.xml`             | Swipe controls, brightness high       |
| `morphe_ic_sc_brightness_low.xml`              | Swipe controls, brightness low        |
| `morphe_ic_sc_brightness_medium.xml`           | Swipe controls, brightness medium     |
| `morphe_ic_sc_speed.xml`                       | Swipe controls, playback speed        |
| `morphe_ic_sc_volume_high.xml`                 | Swipe controls, volume high           |
| `morphe_ic_sc_volume_low.xml`                  | Swipe controls, volume low            |
| `morphe_ic_sc_volume_mute.xml`                 | Swipe controls, volume muted          |
| `morphe_ic_sc_volume_normal.xml`               | Swipe controls, volume normal         |
| `morphe_loop_video_button_off.xml`             | Loop video button, off                |
| `morphe_loop_video_button_on.xml`              | Loop video button, on                 |
| `morphe_loop_video_button_range.xml`           | Loop video button, loop a range       |
| `morphe_mute_video_button_off.xml`             | Mute button, sound on                 |
| `morphe_mute_video_button_on.xml`              | Mute button, muted                    |
| `morphe_niconico_comments_button_off.xml`      | Niconico comments button, hidden      |
| `morphe_niconico_comments_button_on.xml`       | Niconico comments button, shown       |
| `morphe_pip_button.xml`                        | Picture in picture button             |
| `morphe_play_all_button.xml`                   | Play all button                       |
| `morphe_player_captions_off.xml`               | Player captions button, off           |
| `morphe_player_captions_on.xml`                | Player captions button, on            |
| `morphe_player_cast.xml`                       | Player cast button, not connected     |
| `morphe_player_close.xml`                      | Minimal miniplayer close button       |
| `morphe_player_next.xml`                       | Player next video button              |
| `morphe_player_pause.xml`                      | Player pause button                   |
| `morphe_player_play.xml`                       | Player play button                    |
| `morphe_player_previous.xml`                   | Player previous video button          |
| `morphe_player_replay.xml`                     | Player replay button                  |
| `morphe_player_settings.xml`                   | Player settings button                |
| `morphe_reload_video_button.xml`               | Reload video button                   |
| `morphe_save_to_watch_later_button.xml`        | Save to Watch later button            |
| `morphe_sb_adjust.xml`                         | SponsorBlock, adjust segment          |
| `morphe_sb_backward.xml`                       | SponsorBlock, rewind                  |
| `morphe_sb_compare.xml`                        | SponsorBlock, preview segment         |
| `morphe_sb_edit.xml`                           | SponsorBlock, edit segment            |
| `morphe_sb_forward.xml`                        | SponsorBlock, fast forward            |
| `morphe_sb_publish.xml`                        | SponsorBlock, submit segment          |
| `morphe_sb_voting.xml`                         | SponsorBlock, vote                    |
| `morphe_series_tracker_button.xml`             | Series tracker button                 |
| `morphe_sleep_timer_button.xml`                | Sleep timer button                    |
| `morphe_yt_copy.xml`                           | Copy video link button                |
| `morphe_yt_copy_timestamp.xml`                 | Copy video link with timestamp button |
| `morphe_yt_download_button.xml`                | Download button                       |
| `morphe_yt_vot.xml`                            | Voice over translation button         |

### Shorts icon style

| File                             | Replaces                 |
|----------------------------------|--------------------------|
| `morphe_shorts_comment.xml`      | Shorts comments          |
| `morphe_shorts_dislike.xml`      | Shorts dislike           |
| `morphe_shorts_dislike_fill.xml` | Shorts dislike, disliked |
| `morphe_shorts_heart.xml`        | Shorts heart             |
| `morphe_shorts_heart_fill.xml`   | Shorts heart, filled     |
| `morphe_shorts_like.xml`         | Shorts like              |
| `morphe_shorts_like_fill.xml`    | Shorts like, liked       |
| `morphe_shorts_remix.xml`        | Shorts remix             |
| `morphe_shorts_save.xml`         | Shorts save              |
| `morphe_shorts_save_fill.xml`    | Shorts save, saved       |
| `morphe_shorts_share.xml`        | Shorts share             |
