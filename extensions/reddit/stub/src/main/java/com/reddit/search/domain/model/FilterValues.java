package com.reddit.search.domain.model;

import com.reddit.domain.model.search.Query;

import java.util.List;
import java.util.Map;

@SuppressWarnings("unused")
public final class FilterValues {
    public FilterValues(Query query, SearchSortType sortType, SearchSortTimeFrame timeRange, boolean safeSearch,
                        List<?> postTypes, List<?> postIds, String pane, Map<?, ?> filterValues, List<?> options) {
        throw new UnsupportedOperationException("Stub");
    }
}
