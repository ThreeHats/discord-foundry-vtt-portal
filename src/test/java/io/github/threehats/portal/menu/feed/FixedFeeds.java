package io.github.threehats.portal.menu.feed;

import io.github.threehats.portal.format.Modals;
import io.github.threehats.portal.menu.PickerItem;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Picker feeds and choice lists with no relay behind them, for a catalog test. */
public final class FixedFeeds {

    private FixedFeeds() {}

    /** Feeds that serve the rows under one feed name, and no row under every other name. */
    public static RelayPickerFeeds serving(String source, List<PickerItem> rows) {
        RelayPickerFeeds feeds = empty();
        when(feeds.items(eq(source), any())).thenReturn(rows);
        return feeds;
    }

    /** Feeds that serve no row. */
    public static RelayPickerFeeds empty() {
        return mock(RelayPickerFeeds.class);
    }

    /** Choice lists that hold the options under one name, and no option under every other name. */
    public static ChoiceListSource lists(String name, List<Modals.Choice> options) {
        ChoiceListSource lists = noLists();
        when(lists.resolve(eq(name), any())).thenReturn(options);
        return lists;
    }

    /** Choice lists that hold no option. */
    public static ChoiceListSource noLists() {
        return mock(ChoiceListSource.class);
    }
}
