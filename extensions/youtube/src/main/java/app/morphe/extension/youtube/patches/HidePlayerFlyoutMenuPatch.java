/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.text.TextUtils;
import android.view.View;
import android.widget.ListView;

import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.ConversionContext;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.NewElement;
import app.morphe.extension.youtube.patches.utils.FeedVideoCardsPatch;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public final class HidePlayerFlyoutMenuPatch {
    /**
     * Advanced video quality bottom sheet body.
     */
    private static final String ADVANCED_VIDEO_QUALITY_BODY_PATH = "advanced_quality_sheet_content.e";
    /**
     * Advanced video quality bottom sheet header.
     */
    private static final String ADVANCED_VIDEO_QUALITY_HEADER_PATH = "quality_sheet_header.e";
    /**
     * Base video quality bottom sheet header.
     */
    private static final String BASE_VIDEO_QUALITY_HEADER_PATH = "quick_quality_sheet_content.e";
    /**
     * Captions bottom sheet body.
     */
    private static final String CAPTIONS_BODY_PATH = "captions_sheet_content.e";
    /**
     * Captions bottom sheet header.
     */
    private static final String CAPTIONS_HEADER_PATH = "bottom_sheet_header.e";

    /**
     * Key the app shows or hides the On-the-go item with.
     */
    private static final String ON_THE_GO_ITEM_KEY = "/youtube/app/player_overflow_menu/menu_item_on_the_go";

    private static final String[] PLAYER_FLYOUT_HEADER_IDENTIFIERS = new String[]{
            ADVANCED_VIDEO_QUALITY_HEADER_PATH,
            BASE_VIDEO_QUALITY_HEADER_PATH,
            CAPTIONS_HEADER_PATH,
    };

    private static final boolean HIDE_PLAYER_FLYOUT_CAPTIONS_FOOTER = Settings.HIDE_PLAYER_FLYOUT_CAPTIONS_FOOTER.get();
    private static final boolean HIDE_PLAYER_FLYOUT_CAPTIONS_HEADER = Settings.HIDE_PLAYER_FLYOUT_CAPTIONS_HEADER.get();
    private static final boolean HIDE_PLAYER_FLYOUT_QUALITY_FOOTER = Settings.HIDE_PLAYER_FLYOUT_QUALITY_FOOTER.get();
    private static final boolean HIDE_PLAYER_FLYOUT_QUALITY_HEADER = Settings.HIDE_PLAYER_FLYOUT_QUALITY_HEADER.get();

    private static final byte[] EMPTY_BYTE_ARRAY = new byte[0];

    /**
     * Injection point.
     */
    public static void hideNativeBottomSheetFooter(CharSequence path, List<Object> treeNodeResultList) {
        if (HIDE_PLAYER_FLYOUT_CAPTIONS_FOOTER || HIDE_PLAYER_FLYOUT_QUALITY_FOOTER) {
            try {
                final int size = treeNodeResultList.size();
                if (size > 2) {
                    if (Utils.startsWith(path, CAPTIONS_BODY_PATH) && HIDE_PLAYER_FLYOUT_CAPTIONS_FOOTER) {
                        int i = 0;
                        for (Object object : treeNodeResultList) {
                            if (!ConversionContext.ELEMENT_IDENTIFIER_COMPONENT.equals(object.toString())) {
                                if (i == size - 1 && ConversionContext.ELEMENT_IDENTIFIER_CONTAINER.equals(object.toString())) {
                                    continue;
                                } else {
                                    return;
                                }
                            }
                            i++;
                        }

                        treeNodeResultList.remove(size - 1);

                    } else if (Utils.startsWith(path, ADVANCED_VIDEO_QUALITY_BODY_PATH)
                            && HIDE_PLAYER_FLYOUT_QUALITY_FOOTER) {
                        for (Object object : treeNodeResultList) {
                            if (!ConversionContext.ELEMENT_IDENTIFIER_COMPONENT.equals(object.toString())) {
                                return;
                            }
                        }

                        treeNodeResultList.remove(size - 1);
                        treeNodeResultList.remove(size - 2);
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "hideNativeBottomSheetFooter failure", ex);
            }
        }
    }

    /**
     * Injection point.
     * <p>
     * Hides the On-the-go item of accounts with Premium. The item has no upsell parameters, so the bytes
     * of its Litho components have nothing of On-the-go, and only the element has the key of the item.
     */
    public static byte[] hideOnTheGoItem(byte[] bytes) {
        if (!Settings.HIDE_PLAYER_FLYOUT_ON_THE_GO.get()
                || !FeedVideoCardsPatch.getElementText(bytes).contains(ON_THE_GO_ITEM_KEY)) {
            return bytes;
        }

        Logger.printDebug(() -> "Hiding On-the-go item");
        return EMPTY_BYTE_ARRAY;
    }

    /**
     * Injection point.
     */
    public static byte[] hideNativeBottomSheetHeader(byte[] bytes) {
        if (HIDE_PLAYER_FLYOUT_CAPTIONS_HEADER || HIDE_PLAYER_FLYOUT_QUALITY_HEADER) {
            try {
                // Every element is parsed here otherwise, on the main thread. The identifier of
                // a header is also in the bytes of its element, see FeedVideoCardsPatch.getElementText().
                if (FeedVideoCardsPatch.lacksAll(FeedVideoCardsPatch.getElementText(bytes), PLAYER_FLYOUT_HEADER_IDENTIFIERS)) {
                    return bytes;
                }

                var newElement = NewElement.parseFrom(bytes).toBuilder();
                var identifier = newElement.getProperties().getIdentifierProperties().getIdentifier();

                if (Utils.containsAny(identifier, PLAYER_FLYOUT_HEADER_IDENTIFIERS)) {
                    var type = newElement.getType().toBuilder();
                    var componentType = type.getComponentType().toBuilder();
                    var model = componentType.getModel().toBuilder();
                    if (HIDE_PLAYER_FLYOUT_QUALITY_HEADER && model.hasYoutubeModel()) {
                        var youtubeModel = model.getYoutubeModel().toBuilder();
                        var viewModel = youtubeModel.getViewModel().toBuilder();

                        if (viewModel.hasQuickQualitySheetContentViewModel()) {
                            var quickQualitySheetContentViewModel = viewModel
                                    .getQuickQualitySheetContentViewModel().toBuilder();

                            quickQualitySheetContentViewModel.clearQualityHeader();

                            var newQuickQualitySheetContentViewModel = quickQualitySheetContentViewModel.build();
                            viewModel.clearQuickQualitySheetContentViewModel();
                            viewModel.setQuickQualitySheetContentViewModel(newQuickQualitySheetContentViewModel);

                            var newViewModel = viewModel.build();
                            youtubeModel.clearViewModel();
                            youtubeModel.setViewModel(newViewModel);

                            var newYoutubeModel = youtubeModel.build();
                            model.clearYoutubeModel();
                            model.setYoutubeModel(newYoutubeModel);

                            var newModel = model.build();
                            componentType.clearModel();
                            componentType.setModel(newModel);

                            var newComponentType = componentType.build();
                            type.clearComponentType();
                            type.setComponentType(newComponentType);

                            var newType = type.build();
                            newElement.clearType();
                            newElement.setType(newType);

                            return newElement.build().toByteArray();
                        } else if (viewModel.hasQualitySheetHeaderViewModel()) {
                            return EMPTY_BYTE_ARRAY;
                        }
                    } else if (HIDE_PLAYER_FLYOUT_CAPTIONS_HEADER && model.hasBottomSheetHeaderModel()) {
                        // CAPTIONS_HEADER_PATH, 'bottom_sheet_header.e', is used not only
                        // for captions player flyout menu but also in other places:
                        // https://github.com/MorpheApp/morphe-patches/issues/2637.
                        //
                        // Filter only if the bottom sheet title is 'Captions'.
                        String bottomSheetTitle = model.getBottomSheetHeaderModel().getHeaderContent().getTitleText();
                        if (TextUtils.equals(bottomSheetTitle, str("overflow_captions"))) {
                            return EMPTY_BYTE_ARRAY;
                        }
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "hideNativeBottomSheetHeader failure", ex);
            }
        }

        return bytes;
    }

    /**
     * Injection point.
     */
    public static void hideCaptionsOldBottomSheetFooter(ListView listView, View view, Object object, boolean bool) {
        if (HIDE_PLAYER_FLYOUT_CAPTIONS_FOOTER) {
            view = new View(listView.getContext());
        }

        listView.addFooterView(view, object, bool);
    }

    /**
     * Injection point.
     */
    public static View hideCaptionsOldBottomSheetHeader(View parentView, int resId) {
        View headerView = parentView.findViewById(resId);
        Utils.hideViewByRemovingFromParentUnderCondition(
                HIDE_PLAYER_FLYOUT_CAPTIONS_HEADER,
                headerView
        );

        return headerView;
    }

    /**
     * Injection point.
     */
    public static void hideQualityOldBottomSheetFooter(ListView listView, View view, Object object, boolean bool) {
        if (HIDE_PLAYER_FLYOUT_QUALITY_FOOTER) {
            view = new View(listView.getContext());
        }

        listView.addFooterView(view, object, bool);
    }

    /**
     * Injection point.
     */
    public static void hideQualityOldBottomSheetHeader(ListView listView, View view, Object object, boolean bool) {
        if (HIDE_PLAYER_FLYOUT_QUALITY_HEADER) {
            view = new View(listView.getContext());
        }

        listView.addHeaderView(view, object, bool);
    }
}
