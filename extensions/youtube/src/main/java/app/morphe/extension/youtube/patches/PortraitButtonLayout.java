/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7289
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ButtonViewModelHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ToggleButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarItem;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarItemContent;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarViewModel;

/** Changes the visible row only. The same actions in the overflow menu still need their titles. */
final class PortraitButtonLayout {
    private PortraitButtonLayout() {
    }

    static VideoActionBarViewModel customize(VideoActionBarViewModel bar, boolean compact, boolean iconsOnly) {
        VideoActionBarViewModel.Builder result = null;
        // An omitted spacing field selects the template's default 8 dp gap.
        int spacing = bar.getSize().getButtonSpacing();
        if (compact && bar.getActionsCount() > 0 && (spacing == 0 || spacing > 2)) {
            result = bar.toBuilder().setSize(bar.getSize().toBuilder().setButtonSpacing(2));
        }
        if (iconsOnly) {
            for (int i = 0; i < bar.getActionsCount(); i++) {
                VideoActionBarItem action = bar.getActions(i);
                VideoActionBarItemContent content = withoutLabel(action.getContent());
                if (content != action.getContent()) {
                    if (result == null) result = bar.toBuilder();
                    result.setActions(i, action.toBuilder().setContent(content));
                }
            }
        }
        return result == null ? bar : result.build();
    }

    private static VideoActionBarItemContent withoutLabel(VideoActionBarItemContent content) {
        if (content.hasButton()) {
            ButtonViewModel button = withoutLabel(content.getButton());
            if (button != content.getButton()) return content.toBuilder().setButton(button).build();
        } else if (content.hasSaveButton()) {
            var save = content.getSaveButton();
            var holder = save.getToggleButtonViewModel();
            var toggle = withoutLabels(holder.getToggleButtonViewModel());
            if (toggle != holder.getToggleButtonViewModel()) {
                return content.toBuilder().setSaveButton(save.toBuilder()
                        .setToggleButtonViewModel(holder.toBuilder().setToggleButtonViewModel(toggle))).build();
            }
        } else if (content.hasToggleButton()) {
            var toggle = withoutLabels(content.getToggleButton());
            if (toggle != content.getToggleButton()) return content.toBuilder().setToggleButton(toggle).build();
        }
        return content;
    }

    private static ToggleButtonViewModel withoutLabels(ToggleButtonViewModel toggle) {
        ButtonViewModelHolder normal = toggle.getDefaultButtonViewModel();
        ButtonViewModelHolder selected = toggle.getToggledButtonViewModel();
        ButtonViewModel first = withoutLabel(normal.getButtonViewModel());
        ButtonViewModel second = withoutLabel(selected.getButtonViewModel());
        if (first == normal.getButtonViewModel() && second == selected.getButtonViewModel()) return toggle;
        var result = toggle.toBuilder();
        if (first != normal.getButtonViewModel()) result.setDefaultButtonViewModel(normal.toBuilder().setButtonViewModel(first));
        if (second != selected.getButtonViewModel()) result.setToggledButtonViewModel(selected.toBuilder().setButtonViewModel(second));
        return result.build();
    }

    private static ButtonViewModel withoutLabel(ButtonViewModel button) {
        String title = button.getTitle();
        if (title.isEmpty() || (button.getIconName().isEmpty() && button.getImage().getSourcesCount() == 0)
                || button.getTargetId().startsWith("id.video.like") || button.getTargetId().startsWith("id.video.dislike")
                || title.codePoints().anyMatch(Character::isDigit)) {
            return button;
        }
        var result = button.toBuilder().clearTitle();
        if (button.getAccessibilityText().isEmpty()) result.setAccessibilityText(title);
        return result.build();
    }
}
