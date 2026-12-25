// SPDX-License-Identifier: MIT
package de.faserf.videobridge.feeds

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeRssAndImportParserTest {

    @Test
    fun parsesUnauthenticatedYouTubeChannelAtomXml() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns:yt="http://www.youtube.com/xml/schemas/2015"
                  xmlns:media="http://search.yahoo.com/mrss/"
                  xmlns="http://www.w3.org/2005/Atom">
              <id>yt:channel:UC_x5XG1OV2P6uZZ5FSM9Ttw</id>
              <yt:channelId>UC_x5XG1OV2P6uZZ5FSM9Ttw</yt:channelId>
              <title>Google for Developers</title>
              <link rel="alternate" href="https://www.youtube.com/channel/UC_x5XG1OV2P6uZZ5FSM9Ttw"/>
              <published>2007-08-23T00:34:43+00:00</published>
              <entry>
                <id>yt:video:dQw4w9WgXcQ</id>
                <yt:videoId>dQw4w9WgXcQ</yt:videoId>
                <yt:channelId>UC_x5XG1OV2P6uZZ5FSM9Ttw</yt:channelId>
                <title>Android TV Architecture Deep Dive</title>
                <link rel="alternate" href="https://www.youtube.com/watch?v=dQw4w9WgXcQ"/>
                <author><name>Google for Developers</name></author>
                <published>2026-03-10T14:00:00+00:00</published>
                <updated>2026-03-11T09:15:00+00:00</updated>
                <media:group>
                  <media:thumbnail url="https://i2.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg" width="480" height="360"/>
                  <media:description>Learn how modular TV bridges work.</media:description>
                  <media:community>
                    <media:starRating average="4.92"/>
                    <media:statistics views="125430"/>
                  </media:community>
                </media:group>
              </entry>
            </feed>
        """.trimIndent()

        val feed = YouTubeRssAndImportParser.parseChannelAtomXml(xml)
        assertEquals("UC_x5XG1OV2P6uZZ5FSM9Ttw", feed.channelId)
        assertEquals("Google for Developers", feed.title)
        assertEquals(1, feed.entries.size)

        val item = feed.entries.first()
        assertEquals("dQw4w9WgXcQ", item.videoId)
        assertEquals("Android TV Architecture Deep Dive", item.title)
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", item.watchUrl)
        assertEquals("https://i2.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg", item.thumbnailUrl)
        assertEquals("Learn how modular TV bridges work.", item.description)
        assertEquals(125_430L, item.viewCount)
        assertEquals(4.92, item.starRating!!, 0.001)
    }

    @Test
    fun importsOpmlNewPipeJsonAndGoogleTakeoutCsvWithAutoDetection() {
        val opml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <opml version="1.1">
              <body>
                <outline text="YouTube Subscriptions" title="YouTube Subscriptions">
                  <outline type="rss" text="Channel Alpha" title="Channel Alpha"
                    xmlUrl="https://www.youtube.com/feeds/videos.xml?channel_id=UC1111111111111111111111"/>
                  <outline type="rss" text="Channel Alpha Duplicate"
                    xmlUrl="https://www.youtube.com/feeds/videos.xml?channel_id=UC1111111111111111111111"/>
                  <outline type="rss" text="Channel Beta"
                    htmlUrl="https://www.youtube.com/channel/UC2222222222222222222222"/>
                </outline>
              </body>
            </opml>
        """.trimIndent()

        val fromOpml = YouTubeRssAndImportParser.importSubscriptions(opml)
        assertEquals(2, fromOpml.size)
        assertEquals("UC1111111111111111111111", fromOpml[0].channelId)
        assertEquals("Channel Alpha", fromOpml[0].title)
        assertEquals(SubscriptionImportFormat.OPML, fromOpml[0].sourceFormat)
        assertEquals("UC2222222222222222222222", fromOpml[1].channelId)

        val newPipeJson = """
            {
              "app_version": "0.27.4",
              "app_version_int": 1002,
              "subscriptions": [
                {"service_id": 0, "url": "https://www.youtube.com/channel/UC3333333333333333333333", "name": "Tech \"Reviews\""},
                {"service_id": 1, "url": "https://soundcloud.com/ignored", "name": "SoundCloud Artist"}
              ]
            }
        """.trimIndent()

        val fromNewPipe = YouTubeRssAndImportParser.importSubscriptions(newPipeJson)
        assertEquals(1, fromNewPipe.size)
        assertEquals("UC3333333333333333333333", fromNewPipe[0].channelId)
        assertEquals("Tech \"Reviews\"", fromNewPipe[0].title)
        assertEquals(SubscriptionImportFormat.NEWPIPE_JSON, fromNewPipe[0].sourceFormat)

        val takeoutCsv = "\uFEFFChannel Id,Channel Url,Channel Title\n" +
            "UC4444444444444444444444,http://www.youtube.com/channel/UC4444444444444444444444,\"Science, Space & \"\"Tech\"\"\"\n" +
            "UC5555555555555555555555,https://www.youtube.com/channel/UC5555555555555555555555,Open Source Weekly\n"

        val fromTakeout = YouTubeRssAndImportParser.importSubscriptions(takeoutCsv)
        assertEquals(2, fromTakeout.size)
        assertEquals("UC4444444444444444444444", fromTakeout[0].channelId)
        assertEquals("Science, Space & \"Tech\"", fromTakeout[0].title)
        assertEquals(SubscriptionImportFormat.GOOGLE_TAKEOUT_CSV, fromTakeout[0].sourceFormat)
        assertTrue(fromTakeout[1].rssFeedUrl.contains("channel_id=UC5555555555555555555555"))
    }
}
