/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.utils;

import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ComponentType;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.Element;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementModel;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.Model;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.NewElement;

/**
 * Copies of elements that have another model, which is nested in the component of the element.
 */
public final class Elements {

    private Elements() {
    }

    public static Element withModel(Element element, ElementModel model) {
        return withComponent(element, element.getType().getComponentType().toBuilder().setModel(model).build());
    }

    public static Element withComponent(Element element, ComponentType component) {
        return element.toBuilder()
                .setType(element.getType().toBuilder().setComponentType(component))
                .build();
    }

    public static NewElement withModel(NewElement element, Model model) {
        var type = element.getType();
        return element.toBuilder()
                .setType(type.toBuilder().setComponentType(type.getComponentType().toBuilder().setModel(model)))
                .build();
    }
}
