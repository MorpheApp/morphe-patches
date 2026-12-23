/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.requests;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class RouteTest {

    @Test
    public void compileReplacesParametersInOrder() {
        Route route = new Route(Route.Method.POST, "video/{video_id}/segment?category={category}&v=2");

        Route.CompiledRoute compiled = route.compile("abc", "sponsor");

        assertEquals("video/abc/segment?category=sponsor&v=2", compiled.getCompiledRoute());
        assertEquals(Route.Method.POST, compiled.getMethod());
    }

    @Test
    public void compileDoesNotReplaceBracesOfParameterValues() {
        Route route = new Route(Route.Method.GET, "search?q={query}&lang={lang}");

        assertEquals("search?q={lang}&lang=en", route.compile("{lang}", "en").getCompiledRoute());
    }
}
