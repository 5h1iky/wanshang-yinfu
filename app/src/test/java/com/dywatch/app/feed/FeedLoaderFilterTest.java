package com.dywatch.app.feed;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class FeedLoaderFilterTest {

    private static FeedVideo video(String id) {
        return new FeedVideo("t-" + id, "https://example.com/" + id, "", id, "author", 0, 0, 0);
    }

    @Test
    public void filtersSeenAndDuplicatesOnAppend() {
        List<FeedVideo> existing = Collections.singletonList(video("1"));
        List<FeedVideo> incoming = Arrays.asList(video("1"), video("2"), video("2"), video("3"));
        final Set<String> seen = new HashSet<>(Collections.singletonList("3"));

        List<FeedVideo> out = FeedLoader.filterIncoming(existing, incoming, false, new FeedLoader.SeenChecker() {
            @Override
            public boolean isSeen(String awemeId) {
                return seen.contains(awemeId);
            }
        });
        assertEquals(1, out.size());
        assertEquals("2", out.get(0).awemeId);
    }

    @Test
    public void replaceModeAllowsExistingIdsIfNotSeen() {
        List<FeedVideo> existing = Collections.singletonList(video("1"));
        List<FeedVideo> incoming = Arrays.asList(video("1"), video("2"));

        List<FeedVideo> out = FeedLoader.filterIncoming(existing, incoming, true, new FeedLoader.SeenChecker() {
            @Override
            public boolean isSeen(String awemeId) {
                return false;
            }
        });
        assertEquals(2, out.size());
        assertEquals("1", out.get(0).awemeId);
        assertEquals("2", out.get(1).awemeId);
    }

    @Test
    public void allSeenReturnsEmptySoCallerCanPreserveExistingList() {
        List<FeedVideo> out = FeedLoader.filterIncoming(
                Collections.<FeedVideo>emptyList(),
                Arrays.asList(video("1"), video("2")),
                true,
                new FeedLoader.SeenChecker() {
                    @Override
                    public boolean isSeen(String awemeId) {
                        return true;
                    }
                });
        assertTrue(out.isEmpty());
    }
}
