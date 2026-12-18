package com.deepwater.news;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Reading RSS and Atom feeds and sorting items into Deepwater products, without the network. */
class NewsFeedsTest {
    private static final String RSS = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0" xmlns:content="http://purl.org/rss/1.0/modules/content/">
              <channel><title>Some AI news</title>
                <item>
                  <title>New open model makes language learning tutors cheaper</title>
                  <link>https://news.example/tutors</link>
                  <description><![CDATA[<p>A free model &amp; a <b>speech recognition</b> upgrade.</p>]]></description>
                  <pubDate>Fri, 11 Dec 2026 09:30:00 GMT</pubDate>
                </item>
                <item>
                  <title>Retailers try virtual try-on for fashion</title>
                  <link>https://news.example/try-on</link>
                  <pubDate>Thu, 10 Dec 2026 08:00:00 +0000</pubDate>
                </item>
                <item><title>No link, skipped</title></item>
                <item><title>Script link, skipped</title><link>javascript:alert(1)</link></item>
              </channel>
            </rss>
            """;

    private static final String ATOM = """
            <?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <title>Lab blog</title>
              <link rel="self" href="https://lab.example/feed.xml"/>
              <entry>
                <title>Hiring is changing: AI screens CVs</title>
                <link rel="alternate" href="https://lab.example/hiring"/>
                <summary>Employers and recruiters adopt agents.</summary>
                <published>2026-12-09T12:00:00Z</published>
              </entry>
              <entry>
                <title>A faster attention kernel</title>
                <link href="https://lab.example/kernel"/>
                <updated>2026-12-08T12:00:00+01:00</updated>
              </entry>
            </feed>
            """;

    @Test
    void readsRssItemsCleansHtmlAndSkipsItemsWithoutASafeLink() {
        List<NewsFeeds.Item> items = NewsFeeds.parse("Example", RSS);
        assertThat(items)
                .extracting(NewsFeeds.Item::url)
                .containsExactly("https://news.example/tutors", "https://news.example/try-on");
        NewsFeeds.Item first = items.getFirst();
        assertThat(first.summary()).isEqualTo("A free model & a speech recognition upgrade.");
        assertThat(first.publishedAt()).isEqualTo(Instant.parse("2026-12-11T09:30:00Z"));
        assertThat(first.products()).contains("ECHO");
        assertThat(items.get(1).products()).containsExactly("AI_FASHION");
    }

    @Test
    void readsAtomEntriesWithTheirAlternateLink() {
        List<NewsFeeds.Item> items = NewsFeeds.parse("Lab", ATOM);
        assertThat(items)
                .extracting(NewsFeeds.Item::url)
                .containsExactly("https://lab.example/hiring", "https://lab.example/kernel");
        assertThat(items.getFirst().products()).contains("HARBOR", "ASK_DEEPWATER");
        assertThat(items.get(1).products()).containsExactly("PLATFORM");
        assertThat(items.get(1).publishedAt()).isEqualTo(Instant.parse("2026-12-08T11:00:00Z"));
    }

    @Test
    void refusesDoctypesSoAFeedCannotReadServerFiles() {
        String evil = """
                <?xml version="1.0"?>
                <!DOCTYPE rss [<!ENTITY x SYSTEM "file:///etc/passwd">]>
                <rss><channel><item><title>&x;</title><link>https://e.example</link></item></channel></rss>
                """;
        assertThatThrownBy(() -> NewsFeeds.parse("Evil", evil)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sortsByWholeWordsAndFallsBackToPlatform() {
        assertThat(NewsFeeds.classify("Dating apps add AI matchmaking", null)).containsExactly("AMBER");
        assertThat(NewsFeeds.classify("Job market for Danish speakers", "visa rules"))
                .containsExactly("HARBOR");
        // "jobstreet" is not the word "job"; "agentic" is.
        assertThat(NewsFeeds.classify("Jobstreet update", null)).containsExactly("PLATFORM");
        assertThat(NewsFeeds.classify("Agentic coding with MCP", null)).containsExactly("ASK_DEEPWATER");
    }

    @Test
    void readsFeedSettings() {
        assertThat(NewsFeeds.Feed.parse("HF blog|https://huggingface.co/blog/feed.xml"))
                .isEqualTo(new NewsFeeds.Feed("HF blog", "https://huggingface.co/blog/feed.xml"));
        assertThat(NewsFeeds.Feed.parse("not a url")).isNull();
    }
}
