/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6807
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.components;

import com.google.protobuf.ByteString;

import java.util.Set;

import app.morphe.extension.youtube.innertube.ElementTexts.Element;
import app.morphe.extension.youtube.innertube.ElementTexts.ListVideoData;
import app.morphe.extension.youtube.innertube.ElementTexts.VideoData;
import app.morphe.extension.youtube.patches.utils.ProtoNode;

public final class FeedTitleModels {
    private FeedTitleModels() {
    }

    private static void remember(Set<String> titles, String title) {
        if (!title.isEmpty()) titles.add(title);
    }

    private static void rememberVideo(Set<String> titles, VideoData video) {
        if (video.getThumbnail().getIsPlaylist() || video.getThumbnail().getIsMix()) return;

        remember(titles, video.getMetadata().getTitle());
        remember(titles, video.getLockupMetadata().getLockupMetadataViewModel().getTitle().getContent());
    }

    private static void rememberListVideo(Set<String> titles, ListVideoData video) {
        var thumbnail = video.getThumbnail();
        if (thumbnail.getIsPlaylist() || thumbnail.getIsMix() || !thumbnail.getCollectionCountText().isEmpty()) {
            return;
        }

        ByteString title = video.getMetadata().getTitle();
        if (!title.isEmpty()) {
            ProtoNode content = ProtoNode.field(ProtoNode.parse(title.toByteArray()), 1);
            String attributedTitle = content == null ? null : content.decodeText();
            if (attributedTitle != null) {
                remember(titles, attributedTitle);
            } else if (title.isValidUtf8()) {
                remember(titles, title.toStringUtf8());
            }
        }
        remember(titles, video.getLockupMetadata().getLockupMetadataViewModel().getTitle().getContent());
    }

    /**
     * Adds the video titles of the cards of the element, and not the titles of playlists and mixes.
     */
    public static void collect(Element element, Set<String> titles) {
        var model = element.getType().getComponentType().getModel();
        var holder = model.getYoutubeModel().getViewModel();
        if (model.hasVideoWithContextModel()) {
            rememberVideo(titles, model.getVideoWithContextModel().getData().getVideoData());
        } else if (model.hasCompactVideoModel()) {
            rememberListVideo(titles, model.getCompactVideoModel().getData().getVideoData());
        } else if (model.hasGridVideoModel()) {
            rememberListVideo(titles, model.getGridVideoModel().getData());
        } else if (model.hasCompactVideoMetadataModel()) {
            remember(titles, model.getCompactVideoMetadataModel().getMetadata().getTitle());
        } else if (holder.hasLockupViewModel()) {
            var card = holder.getLockupViewModel();
            if (card.getContentImage().hasThumbnailViewModel()) {
                remember(titles, card.getMetadata().getLockupMetadataViewModel().getTitle().getContent());
            }
        } else if (model.hasShortsVideoCellModel() || holder.hasShortsLockupViewModel()) {
            var shortCard = model.hasShortsVideoCellModel() ? model.getShortsVideoCellModel().getData()
                    : holder.getShortsLockupViewModel();
            remember(titles, shortCard.getTitle().getText().getContent());
        } else if (model.hasHorizontalShelfModel()) {
            for (var item : model.getHorizontalShelfModel().getData().getItemsList()) {
                if (item.hasVideo()) {
                    rememberVideo(titles, item.getVideo().getVideoData());
                } else {
                    collect(item.getElementContainer().getElementHolder().getElement(), titles);
                }
            }
        }
        for (var child : element.getChildrenList()) {
            collect(child, titles);
        }
    }
}
